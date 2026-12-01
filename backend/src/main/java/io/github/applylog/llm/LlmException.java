package io.github.applylog.llm;

/** LLM 호출 실패. 부르는 쪽은 사용자에게 직접 입력·확인함 등으로 안내한다. */
public class LlmException extends RuntimeException {

	public LlmException(String message, Throwable cause) {
		super(message, cause);
	}

}
