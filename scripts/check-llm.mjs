// LLM 서버(데스크톱 Ollama 등 OpenAI 호환 API) 연결과 기본 성능을 확인한다. 이슈 #4.
// 쓰는 법: node scripts/check-llm.mjs [--url=http://192.168.0.10:11434/v1] [--model=qwen3:8b] [--think]
// 인자가 없으면 .env의 LLM_BASE_URL, LLM_MODEL, LLM_API_KEY를 쓴다. 모델이 비어 있으면 서버의 첫 모델을 쓴다.
// 메일은 지어낸 가짜 한 통만 쓴다. 실제 메일을 넣지 말 것.
import { join } from 'node:path'
import { parseArgs } from 'node:util'

try {
  process.loadEnvFile(join(import.meta.dirname, '..', '.env'))
} catch {
  // .env가 없으면 인자와 셸 환경변수만 쓴다
}

const { values: args } = parseArgs({
  options: { url: { type: 'string' }, model: { type: 'string' }, think: { type: 'boolean', default: false } },
})
const baseUrl = (args.url ?? process.env.LLM_BASE_URL ?? '').replace(/\/+$/, '')
let model = args.model ?? process.env.LLM_MODEL ?? ''
const apiKey = process.env.LLM_API_KEY ?? ''
// Qwen3 생각 모드 끄기: Ollama /v1은 reasoning_effort "none"을 think=false로 바꾼다.
// 근거: https://github.com/ollama/ollama/blob/main/docs/api/openai-compatibility.mdx (reasoning_effort 항목)
const reasoningEffort = args.think ? undefined : 'none'

if (!baseUrl) {
  console.error('LLM_BASE_URL이 없다. .env에 넣거나 --url=http://<데스크톱 IP>:11434/v1 로 넘길 것.')
  process.exit(1)
}

const LABELS = ['RECEIVED', 'DOCUMENT_PASSED', 'CODING_TEST', 'INTERVIEW', 'FINAL_PASSED', 'REJECTED', 'IRRELEVANT']
// 지어낸 메일. 회사·사람·내용 모두 가짜.
const FAKE_MAIL = `보낸 사람: 채용팀 <recruit@example.com>
제목: [가나다소프트] 2026 하반기 백엔드 개발자 서류 전형 결과 안내
본문: 안녕하세요, 가나다소프트 채용팀입니다. 홍길동 님께서 지원해 주신 백엔드 개발자 포지션 서류 전형에 합격하셨음을 알려 드립니다.
다음 단계인 온라인 코딩테스트 일정은 별도로 안내드리겠습니다. 감사합니다.`

const rows = []
const headers = { 'Content-Type': 'application/json', ...(apiKey && { Authorization: `Bearer ${apiKey}` }) }

async function step(name, timeoutMs, fn) {
  const start = performance.now()
  try {
    const { usage, note } = await fn(AbortSignal.timeout(timeoutMs))
    rows.push(row(name, true, start, usage, note))
    return true
  } catch (e) {
    rows.push(row(name, false, start, undefined, explain(e)))
    return false
  }
}

function row(name, ok, start, usage, note) {
  return {
    단계: name,
    결과: ok ? '성공' : '실패',
    'ms': Math.round(performance.now() - start),
    입력토큰: usage?.prompt_tokens ?? '-',
    출력토큰: usage?.completion_tokens ?? '-',
    비고: note ?? '',
  }
}

function explain(e) {
  if (e?.name === 'TimeoutError') return '시간 초과'
  if (e?.cause?.code) return `연결 실패(${e.cause.code})`
  return e?.message ?? String(e)
}

async function chat(signal, body) {
  const res = await fetch(`${baseUrl}/chat/completions`, {
    method: 'POST',
    headers,
    signal,
    body: JSON.stringify({ model, temperature: 0, stream: false, ...(reasoningEffort && { reasoning_effort: reasoningEffort }), ...body }),
  })
  if (!res.ok) throw new Error(`HTTP ${res.status} ${(await res.text()).slice(0, 200)}`)
  const json = await res.json()
  const msg = json.choices?.[0]?.message ?? {}
  const thought = msg.reasoning ?? msg.reasoning_content
  return { msg, usage: json.usage, thinkNote: thought ? `생각 출력 있음(${thought.length}자)` : '' }
}

// ① 연결
const connected = await step('① /models 연결', 5_000, async (signal) => {
  const res = await fetch(`${baseUrl}/models`, { headers, signal })
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  const ids = ((await res.json()).data ?? []).map((m) => m.id)
  if (ids.length === 0) throw new Error('서버에 모델이 하나도 없다')
  if (!model) model = ids[0]
  if (!ids.includes(model)) throw new Error(`모델 ${model}이 없다. 있는 모델: ${ids.join(', ')}`)
  return { note: `모델 ${ids.length}개: ${ids.join(', ')}` }
})

if (connected) {
  // ② 분류 (첫 호출은 모델을 메모리에 올리느라 오래 걸리기도 한다)
  await step('② 메일 분류(JSON)', 300_000, async (signal) => {
    const { msg, usage, thinkNote } = await chat(signal, {
      response_format: { type: 'json_object' },
      messages: [
        {
          role: 'system',
          content: `채용 메일을 분류한다. 다음 JSON만 답한다: {"label": ${LABELS.map((l) => `"${l}"`).join('|')}, "confidence": 0~1 숫자}`,
        },
        { role: 'user', content: FAKE_MAIL },
      ],
    })
    const out = JSON.parse(msg.content)
    if (!LABELS.includes(out.label)) throw new Error(`모르는 라벨: ${out.label}`)
    if (!(out.confidence >= 0 && out.confidence <= 1)) throw new Error(`confidence 범위 밖: ${out.confidence}`)
    return { usage, note: [`${out.label} (${out.confidence}), 기대값 DOCUMENT_PASSED`, thinkNote].filter(Boolean).join(', ') }
  })

  // ③ 도구 호출
  await step('③ 도구 호출(tools)', 300_000, async (signal) => {
    const { msg, usage, thinkNote } = await chat(signal, {
      tools: [
        {
          type: 'function',
          function: {
            name: 'record_stage',
            description: '지원 건의 전형 단계를 기록한다',
            parameters: {
              type: 'object',
              properties: { company: { type: 'string' }, label: { type: 'string', enum: LABELS } },
              required: ['company', 'label'],
            },
          },
        },
      ],
      messages: [{ role: 'user', content: `이 메일의 회사와 단계를 record_stage로 기록해 줘.\n\n${FAKE_MAIL}` }],
    })
    const call = msg.tool_calls?.find((c) => c.function?.name === 'record_stage')
    if (!call) throw new Error(`도구를 호출하지 않았다. 답: ${(msg.content ?? '').slice(0, 80)}`)
    return { usage, note: [`record_stage(${call.function.arguments})`, thinkNote].filter(Boolean).join(', ') }
  })
}

console.log(`서버: ${baseUrl}`)
console.log(`모델: ${model || '(못 정함)'}`)
console.log(`생각 모드: ${reasoningEffort ? '끔 (reasoning_effort=none)' : '켬 (--think)'}`)
console.table(rows)

if (rows.some((r) => r.결과 === '실패')) {
  if (!connected && /연결 실패|시간 초과/.test(rows[0].비고)) {
    console.error(`LLM 서버에 연결하지 못했다(${baseUrl}). 확인할 것:
  1. 데스크톱이 켜져 있고 Ollama가 돌고 있는가 (데스크톱 브라우저로 http://127.0.0.1:11434 를 열어 본다)
  2. 데스크톱 OLLAMA_HOST가 0.0.0.0:11434인가 (scripts/desktop/ollama-setup.ps1)
  3. 두 PC가 같은 공유기에 있고 데스크톱 네트워크가 '개인'인가 (방화벽은 개인 네트워크에서만 열린다)
  4. LLM_BASE_URL의 IP가 데스크톱의 현재 IP와 같은가`)
  }
  process.exit(1)
}
