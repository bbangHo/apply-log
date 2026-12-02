# apply-log

취준생용 지원 현황 관리 앱입니다.
Gmail만 연결하면 서류합격·면접·불합격 메일을 읽고 지원 현황을 알아서 고칩니다.

- 지원한 곳을 칸반으로 한눈에 봅니다.
- 결과 메일이 오면 해당 지원의 단계와 결과가 자동으로 바뀝니다.
- 확신이 낮은 메일은 자동으로 반영하지 않고 확인함에 모읍니다.
- 공고 글을 붙여넣으면 회사·직무·마감일을 채워 지원을 만듭니다.
- 메일 분류는 기본으로 내 PC의 LLM(Ollama)이 합니다. 메일이 외부로 나가지 않습니다.

> 1차 MVP를 만드는 중입니다. 진행 상황은 [스펙 이슈 #2](https://github.com/bbangHo/apply-log/issues/2)에 있습니다.

## 화면

UI 설계([#5](https://github.com/bbangHo/apply-log/issues/5))가 끝나면 채웁니다.

## 실행

필요한 것: Docker Desktop, Git.

```bash
git clone https://github.com/bbangHo/apply-log.git
cd apply-log
cp .env.example .env    # 아래 안내대로 .env를 채운다
docker compose up --build
```

- 화면: http://localhost:5173
- API: http://localhost:8080
- 모든 포트는 `127.0.0.1`에만 열립니다. 같은 네트워크의 다른 기기에서는 접속할 수 없습니다.

`docker compose up`만으로는 LLM이 뜨지 않습니다. 아래 "LLM 준비"를 따로 해야 합니다.

## .env 채우기

| 항목 | 넣을 값 |
|---|---|
| `DB_USERNAME`, `DB_PASSWORD` | 그대로 둬도 됩니다. DB는 로컬에서만 열립니다. |
| `LLM_BASE_URL`, `LLM_MODEL`, `LLM_API_KEY` | 아래 "LLM 준비" 참고 |
| `GMAIL_ADDRESS`, `GMAIL_APP_PASSWORD`, `GMAIL_LABEL` | 아래 "Gmail 연결" 참고 |

## Gmail 연결

앱은 Gmail에서 채용 라벨이 붙은 메일만 IMAP으로 읽습니다. 다른 메일은 읽지 않습니다.

1. **2단계 인증 켜기:** Google 계정 → 보안 → 2단계 인증.
2. **앱 비밀번호 만들기:** https://myaccount.google.com/apppasswords 에서 이름을 `apply-log`로 만들고, 나온 16자리를 `GMAIL_APP_PASSWORD`에 넣습니다. 계정 비밀번호를 넣으면 안 됩니다.
3. **채용 라벨 만들기:** Gmail에서 `채용` 같은 라벨을 만들고, 그 이름을 `GMAIL_LABEL`에 넣습니다.
4. **필터 걸기:** Gmail 설정 → 필터 및 차단된 주소 → 새 필터. 제목에 `지원 OR 서류 OR 면접 OR 합격 OR 전형`처럼 채용 메일에 자주 나오는 말을 넣고, "라벨 적용: 채용"을 고릅니다. "일치하는 대화에도 필터 적용"을 체크하면 지난 메일에도 붙습니다.
5. `GMAIL_ADDRESS`에 Gmail 주소를 넣습니다.

필터에 빠진 채용 메일은 Gmail에서 직접 라벨을 붙이면 다음에 읽습니다.

## LLM 준비

메일 분류와 공고 파싱은 OpenAI 호환 API 하나로 부릅니다([ADR 0003](docs/adr/0003-LLM은-OpenAI-호환-API-기본은-호스트-Ollama.md)).
기본은 Docker 밖, 내 PC에 직접 설치한 Ollama입니다.

### 같은 PC에서 Ollama 쓰기

1. https://ollama.com 에서 Ollama를 설치합니다.
2. 모델을 내려받습니다: `ollama pull qwen3:8b`
3. `.env`는 기본값 그대로 두고 `LLM_MODEL=qwen3:8b`만 넣습니다.

### 다른 PC(GPU 데스크톱)의 Ollama 쓰기

노트북에서 앱을 띄우고, 같은 집 네트워크의 데스크톱 GPU로 분류를 돌리는 방법입니다.

1. 데스크톱의 관리자 PowerShell에서 설치 스크립트를 실행합니다.
   ```powershell
   cd $env:TEMP
   Invoke-WebRequest https://raw.githubusercontent.com/bbangHo/apply-log/main/scripts/desktop/ollama-setup.ps1 -OutFile ollama-setup.ps1
   powershell -ExecutionPolicy Bypass -File .\ollama-setup.ps1
   ```
   Ollama 설치, 모델 저장 위치(`E:\ollama`), 방화벽, 모델 두 개(합쳐서 약 24GB) 내려받기를 합니다.
2. 스크립트가 마지막에 출력하는 `LLM_BASE_URL=...` 줄과 `LLM_MODEL=qwen3:8b`를 노트북 `.env`에 넣습니다.
3. 노트북에서 연결을 확인합니다: `node scripts/check-llm.mjs`

주의할 점:

- **Ollama에는 로그인이 없습니다.** 같은 공유기에 붙은 기기는 누구나 데스크톱 Ollama를 쓸 수 있습니다. 공용 와이파이에서는 켜 두지 마세요.
- **Tailscale을 쓰면 집 밖에서도 됩니다.** 데스크톱에 Tailscale이 있으면 스크립트가 Tailscale 주소(`100.64.0.0/10`)에서 오는 접속만 받는 방화벽 규칙을 따로 만듭니다. 공유기 없이 공인 IP가 바로 붙은 PC라면 이 방법을 쓰세요.
- **재부팅하면 Ollama가 꺼집니다.** Ollama 앱을 다시 켜야 합니다.

### GPU가 없을 때

OpenAI 호환 유료 API를 쓸 수 있습니다. `LLM_BASE_URL`, `LLM_API_KEY`, `LLM_MODEL`을 그 서비스 값으로 바꿉니다.
이때는 메일 내용이 그 서비스로 전송됩니다.

## 개인정보 원칙

- **메일은 기본으로 내 PC 밖으로 나가지 않습니다.** 로컬 LLM이 기본값입니다.
- **채용 라벨 메일만 읽습니다.**
- **`.env`는 커밋하지 않습니다.** 앱 비밀번호와 API 키가 들어 있습니다. `.gitignore`에 이미 들어 있습니다.
- **실제 메일은 커밋하지 않습니다.** 테스트와 프로토타입에는 지어낸 메일만 씁니다. 실제 메일을 보관할 때는 `.gitignore`에 들어 있는 `private/` 폴더에 둡니다.

## 글꼴

앱과 디자인 파일 모두 [Pretendard](https://github.com/orioncactus/pretendard)(SIL OFL, 무료)를 씁니다.

### 앱 화면 (도커로 띄울 때)

따로 할 일이 없습니다.
글꼴 파일은 `frontend`의 npm 패키지 `pretendard`(버전 고정 `1.3.9`)에 들어 있고, 빌드할 때 앱에 함께 묶입니다.
PC에 Pretendard가 없어도 `docker compose up --build`로 띄운 화면은 같은 글꼴로 보입니다.
브라우저는 화면에 나온 글자에 필요한 조각만 내려받습니다.

### 디자인 파일 (FigCraft로 열 때)

`docs/ui/지원함-디자인.figcraft`는 PC에 설치된 글꼴을 씁니다.
Pretendard가 없으면 다른 글꼴로 바뀌어 보이고, 글자 폭이 달라져 줄바꿈과 크기가 어긋납니다.
파일을 열기 전에 아래 네 굵기를 설치하세요.

- Windows (관리자 권한 필요 없음): PowerShell에서 실행합니다.
  ```powershell
  $dst = "$env:LOCALAPPDATA\Microsoft\Windows\Fonts"; New-Item -ItemType Directory -Force $dst | Out-Null
  foreach ($w in 'Regular','Medium','SemiBold','Bold') {
    $f = "Pretendard-$w.otf"
    Invoke-WebRequest "https://cdn.jsdelivr.net/npm/pretendard@1.3.9/dist/public/static/$f" -OutFile "$dst\$f"
    New-ItemProperty 'HKCU:\Software\Microsoft\Windows NT\CurrentVersion\Fonts' -Name "Pretendard $w (OpenType)" -Value "$dst\$f" -Force | Out-Null
  }
  ```
- macOS: `brew install --cask font-pretendard`
- 설치한 뒤 FigCraft를 다시 켭니다. 이미 켜 둔 상태라면 메뉴에서 글꼴 다시 읽기(`text.rescanFonts`)를 실행합니다.

## 문서

- [제품 정의](docs/제품-정의.md)
- [MVP 범위](docs/MVP-범위.md)
- [업무 규칙](docs/규칙.md)
- [용어집](GLOSSARY.md)
- [ADR](docs/adr/)
- [API](docs/api/openapi.yaml)

## 라이선스

[MIT](LICENSE)
