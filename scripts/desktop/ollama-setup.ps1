# 데스크톱(GPU 있는 Windows)에 Ollama와 후보 모델 두 개를 준비한다. 이슈 #4, ADR 0003.
# 관리자 PowerShell에서 한 번 실행한다. 다시 실행해도 안전하다(이미 된 단계는 건너뜀).
#   파일을 받은 폴더에서: powershell -ExecutionPolicy Bypass -File .\ollama-setup.ps1
# 이 파일은 UTF-8(BOM)로 저장한다. BOM이 없으면 Windows PowerShell 5.1에서 한글이 깨진다.

$ErrorActionPreference = 'Stop'

$ModelsDir = 'E:\ollama'
$OllamaHost = '0.0.0.0:11434'
$Port = 11434
$RuleName = 'apply-log Ollama 11434 (LAN)'
$TsRuleName = 'apply-log Ollama 11434 (Tailscale)'
# 태그 출처: https://ollama.com/library/qwen3/tags (2026-11-30 확인)
# qwen3:8b는 qwen3:8b-q4_K_M과 같은 파일이다.
# qwen3:30b-a3b는 생각 전용 모델(thinking-2507)이라 생각을 끌 수 없다. 그래서 생각을 끌 수 있는 원래 하이브리드 Q4 태그를 쓴다.
$Models = @('qwen3:8b', 'qwen3:30b-a3b-q4_K_M')

function Ok($msg) { Write-Host "[성공] $msg" -ForegroundColor Green }
function Skip($msg) { Write-Host "[건너뜀] $msg" -ForegroundColor DarkGray }
function Warn($msg) { Write-Host "[주의] $msg" -ForegroundColor Yellow }
function Fail($msg) { Write-Host "[실패] $msg" -ForegroundColor Red; exit 1 }

# 0. 관리자 확인 (방화벽 규칙에 필요)
$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) { Fail '관리자 권한이 필요하다. PowerShell을 "관리자 권한으로 실행"한 뒤 다시 실행할 것.' }

# 1. Ollama 설치
$exe = Join-Path $env:LOCALAPPDATA 'Programs\Ollama\ollama.exe'
if ((Get-Command ollama -ErrorAction SilentlyContinue) -or (Test-Path $exe)) {
    Skip 'Ollama가 이미 깔려 있다.'
} else {
    try {
        winget install --id Ollama.Ollama -e --accept-source-agreements --accept-package-agreements
        if ($LASTEXITCODE -ne 0) { throw "winget 종료 코드 $LASTEXITCODE" }
        Ok 'Ollama 설치'
    } catch { Fail "Ollama 설치: $_" }
}
if (-not (Get-Command ollama -ErrorAction SilentlyContinue)) {
    if (Test-Path $exe) { $env:Path += ";$(Split-Path $exe)" } else { Fail "ollama.exe를 찾지 못했다($exe). 새 PowerShell 창에서 다시 실행할 것." }
}

# 2. 사용자 환경변수
try {
    New-Item -ItemType Directory -Force -Path $ModelsDir | Out-Null
    foreach ($kv in @(@('OLLAMA_MODELS', $ModelsDir), @('OLLAMA_HOST', $OllamaHost))) {
        $name, $value = $kv
        if ([Environment]::GetEnvironmentVariable($name, 'User') -eq $value) {
            Skip "$name=$value 이미 설정됨"
        } else {
            [Environment]::SetEnvironmentVariable($name, $value, 'User')
            Ok "$name=$value 설정"
        }
        Set-Item "Env:$name" $value  # 아래에서 띄우는 Ollama가 바로 쓰도록
    }
} catch { Fail "환경변수 설정: $_" }

# 3. 방화벽: 개인 네트워크 + 같은 서브넷에서만 11434 허용 (인터넷 노출 금지)
try {
    if (Get-NetFirewallRule -DisplayName $RuleName -ErrorAction SilentlyContinue) {
        Skip "방화벽 규칙 '$RuleName'이 이미 있다."
    } else {
        New-NetFirewallRule -DisplayName $RuleName -Direction Inbound -Protocol TCP -LocalPort $Port `
            -Action Allow -Profile Private -RemoteAddress LocalSubnet | Out-Null
        Ok "방화벽 규칙 추가: TCP $Port, Private 프로필, LocalSubnet만"
    }
    # Tailscale이 있으면 tailnet 주소(100.64.0.0/10)에서만 오는 접속도 연다. Tailscale 어댑터는 '공용'으로 잡히기도 해서 프로필은 Any
    $tsIp = (Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
        Where-Object IPAddress -match '^100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.' | Select-Object -First 1).IPAddress
    if ($tsIp) {
        if (Get-NetFirewallRule -DisplayName $TsRuleName -ErrorAction SilentlyContinue) {
            Skip "방화벽 규칙 '$TsRuleName'이 이미 있다."
        } else {
            New-NetFirewallRule -DisplayName $TsRuleName -Direction Inbound -Protocol TCP -LocalPort $Port `
                -Action Allow -Profile Any -RemoteAddress 100.64.0.0/10 | Out-Null
            Ok "방화벽 규칙 추가: TCP $Port, Tailscale 주소(100.64.0.0/10)만"
        }
    }
    $public = Get-NetConnectionProfile | Where-Object NetworkCategory -eq 'Public'
    if ($public -and -not $tsIp) {
        Warn "지금 네트워크($($public.Name -join ', '))가 '공용'이라 노트북이 접속하지 못한다. 설정 > 네트워크 > 네트워크 프로필을 '개인'으로 바꿀 것."
    }
} catch { Fail "방화벽 규칙: $_" }

# 4. Ollama 다시 띄우기 (새 환경변수 적용)
try {
    Get-Process -Name 'ollama app', 'ollama' -ErrorAction SilentlyContinue | Stop-Process -Force
    Start-Process -FilePath (Get-Command ollama).Source -ArgumentList 'serve' -WindowStyle Hidden
    $ready = $false
    foreach ($i in 1..30) {
        try { Invoke-RestMethod "http://127.0.0.1:$Port/api/version" -TimeoutSec 2 | Out-Null; $ready = $true; break } catch { Start-Sleep 1 }
    }
    if (-not $ready) { throw '30초 안에 응답이 없다' }
    Ok "Ollama 서버 실행 (모델 폴더 $ModelsDir, 주소 $OllamaHost)"
    Warn '이 창에서 띄운 서버는 재부팅하면 꺼진다. 재부팅 뒤에는 시작 메뉴의 Ollama 앱을 켜면 된다(환경변수는 저장됨).'
} catch { Fail "Ollama 서버 실행: $_" }

# 5. 모델 내려받기
$env:OLLAMA_HOST = "127.0.0.1:$Port"  # CLI가 0.0.0.0으로 접속하다 실패하지 않게 이 창에서만 바꾼다
$installed = (ollama list) -join "`n"
foreach ($m in $Models) {
    if ($installed -match "(?m)^$([regex]::Escape($m))\s") { Skip "모델 $m 이미 있음"; continue }
    ollama pull $m
    if ($LASTEXITCODE -ne 0) { Fail "모델 $m 내려받기 (종료 코드 $LASTEXITCODE)" }
    Ok "모델 $m 내려받기"
}

# 6. 노트북 .env에 넣을 주소
$ip = Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' } |
    ForEach-Object { $_.IPv4Address.IPAddress } |
    Where-Object { $_ -match '^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)' } | Select-Object -First 1
if ($ip) { Ok "데스크톱 사설 IP: $ip" }
elseif ($tsIp) { $ip = $tsIp; Ok "사설 IP가 없어 Tailscale IP를 쓴다: $ip (노트북도 Tailscale에 로그인해 있어야 한다)" }
else { Fail '사설 IP도 Tailscale IP도 찾지 못했다. ipconfig로 IPv4 주소를 직접 확인할 것.' }
Write-Host ''
Write-Host '노트북 .env에 아래 줄을 넣는다:'
Write-Host "LLM_BASE_URL=http://${ip}:$Port/v1" -ForegroundColor Cyan
Write-Host '공유기가 IP를 바꾸기도 한다. 바뀌면 공유기에서 이 PC에 고정 IP(DHCP 예약)를 주거나 스크립트를 다시 실행할 것.'
