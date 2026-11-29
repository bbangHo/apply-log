// docs/규칙.md의 규칙 ID(BR-..., I1~)마다 테스트 파일에 그 ID가 있는지 센다.
// 테스트 없는 규칙이 있어도 실패하지 않는다(개수 보고만). 규칙을 하나도 못 읽으면 실패한다.
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'

const root = join(import.meta.dirname, '..')

// 규칙 정의는 굵게 쓴 ID로 시작한다: - **BR-PRG-01** ...
const rules = [...readFileSync(join(root, 'docs/규칙.md'), 'utf8').matchAll(/^- \*\*((?:BR-[A-Z]+-\d+)|(?:I\d+))\*\*/gm)].map((m) => m[1])
if (rules.length === 0) {
  console.error('docs/규칙.md에서 규칙 ID를 하나도 찾지 못했다. 형식이 바뀌었는지 확인할 것.')
  process.exit(1)
}

const testFiles = (dir, isTest) => {
  try {
    return readdirSync(join(root, dir), { recursive: true })
      .filter((f) => isTest(String(f)))
      .map((f) => join(root, dir, String(f)))
  } catch {
    return [] // 폴더가 없으면 테스트도 없다
  }
}
const files = [
  ...testFiles('backend/src/test', (f) => f.endsWith('.java')),
  ...testFiles('frontend/src', (f) => /\.(test|spec)\.[cm]?[jt]sx?$/.test(f)),
]
const text = files.map((f) => readFileSync(f, 'utf8')).join('\n')

// I1이 I10에 걸리지 않게 앞뒤 경계를 둔다.
const covered = rules.filter((id) => new RegExp(`(?<![\\w-])${id}(?![\\w-])`).test(text))
const missing = rules.filter((id) => !covered.includes(id))

console.log(`규칙 ${rules.length}개 중 테스트 있는 규칙 ${covered.length}개 (테스트 파일 ${files.length}개 검사)`)
console.log(`테스트 없는 ID: ${missing.length ? missing.join(', ') : '없음'}`)
