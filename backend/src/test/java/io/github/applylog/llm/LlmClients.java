package io.github.applylog.llm;

import java.time.Duration;

/** 패키지 밖(분류 모델 비교 도구, #4)에서 앱과 같은 LLM 클라이언트를 만든다. */
public final class LlmClients {

	private LlmClients() {
	}

	/** 앱 기본값과 같게 API 키 없이 생각 모드를 끈다 (application.properties) */
	public static LlmClient openAi(String baseUrl, String model, Duration timeout) {
		return new OpenAiCompatibleLlmClient(baseUrl, model, "", "none", timeout);
	}

	/** 호출 기록(DB) 없이 클라이언트만 부르는 LlmService. 평가·테스트용 */
	public static LlmService withoutRecord(LlmClient client) {
		return new LlmService(client, null) {
			@Override
			public String askJson(long userId, LlmPurpose purpose, Long mailEventId, String system, String user) {
				try {
					return client.chatJson(system, user).content();
				}
				catch (RuntimeException e) {
					throw e instanceof LlmException llm ? llm : new LlmException("LLM 호출 실패: " + e.getMessage(), e);
				}
			}
		};
	}

}
