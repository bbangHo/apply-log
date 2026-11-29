# Gmail "채용" 라벨을 IMAP으로 직접 읽는다

혼자 로컬에서 쓰는 셀프호스팅 앱이라, 결과 메일을 forward 받는 대신 사용자 본인의 Gmail에서 "채용" 라벨이 붙은 메일만 앱 비밀번호 + IMAP으로 읽는다.
Gmail API(OAuth)는 restricted scope라 공개 배포 시 구글 보안 심사가 필요하고, forward 방식은 수신용 도메인·메일 서버나 전용 계정, 전달 인증 메일 처리가 필요해 1인 사용에는 과하다.

## Considered Options

- Gmail API + OAuth: 공개 서비스로 내려면 보안 심사가 필요해 제외.
- 도메인 + Cloudflare Email Routing으로 forward 수신: 도메인 구매 비용이 들어 제외.
- DuckDNS + 메일 서버 직접 운영: 25번 포트 개방, 서버가 꺼지면 수신 지연·반송이 생겨 제외.

## Consequences

- 메일 수신은 "메일 출처" 하나로 분리해 둔다. 서비스화할 때는 출처만 forward 수신 계정으로 바꾸고 분류 이후 단계는 그대로 쓴다.
- 사용자는 2단계 인증과 앱 비밀번호, Gmail 라벨 필터를 직접 설정해야 한다.
