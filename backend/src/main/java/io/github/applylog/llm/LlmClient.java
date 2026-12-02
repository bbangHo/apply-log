package io.github.applylog.llm;

/**
 * LLM 모델 한 번 부르기. 테스트에서는 정해진 답을 돌려주는 가짜로 바꾼다.
 * 호출 기록(BR-LLM-01)은 이 이음매 바깥(LlmService)이 남긴다.
 */
public interface LlmClient {

	/** 기록에 남길 모델 이름 */
	String model();

	/**
	 * system·user 메시지를 보내고 JSON 객체 하나로 답을 받는다.
	 * @throws LlmException 연결 실패, 시간 초과, HTTP 오류, 빈 답
	 */
	LlmReply chatJson(String system, String user);

	/** 연결 확인 (BR-SET-01). 테스트용 가짜는 늘 연결된 것으로 본다. */
	default LlmCheck check() {
		return new LlmCheck(true, model(), model() + " 연결됨");
	}

}
