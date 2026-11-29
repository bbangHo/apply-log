# LLM은 OpenAI 호환 API 하나로 부르고, 기본값은 호스트에 직접 설치한 Ollama

메일 분류와 공고 파싱은 OpenAI 호환 API 클라이언트 하나로 호출한다.
기본값은 로컬 Ollama이고, GPU가 없는 사용자는 `.env`의 주소·키·모델명만 바꿔 유료 API(OpenAI 호환 엔드포인트)를 쓴다.
Ollama는 Docker 컨테이너가 아니라 호스트(Windows)에 직접 설치하고, 앱 컨테이너는 `host.docker.internal:11434`로 부른다.
Docker 안에서 GPU를 쓰려면 WSL2와 NVIDIA 컨테이너 설정이 필요해 셀프호스팅 설치에서 막히기 쉽기 때문이다.

## Consequences

- `docker compose up`만으로는 LLM이 뜨지 않는다. README에 Ollama 설치와 모델 내려받기를 따로 적는다.
- 후보 모델은 Qwen3 8B(Q4)와 Qwen3-30B-A3B(Q4)이고, 프로토타입에서 정확도·속도를 재서 기본 모델을 정한다.
