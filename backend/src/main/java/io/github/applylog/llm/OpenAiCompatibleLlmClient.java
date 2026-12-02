package io.github.applylog.llm;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** OpenAI 호환 /chat/completions 클라이언트 (ADR 0003). 기본은 호스트 Ollama, .env로 주소·모델·키를 바꾼다. */
@Component
class OpenAiCompatibleLlmClient implements LlmClient {

	@JsonIgnoreProperties(ignoreUnknown = true)
	record ChatResponse(List<Choice> choices, Usage usage) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Choice(Message message) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Message(String content) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Usage(Integer prompt_tokens, Integer completion_tokens) {
	}

	private final RestClient http;

	private final String model;

	private final String reasoningEffort;

	OpenAiCompatibleLlmClient(@Value("${applylog.llm.base-url}") String baseUrl,
			@Value("${applylog.llm.model}") String model, @Value("${applylog.llm.api-key}") String apiKey,
			@Value("${applylog.llm.reasoning-effort}") String reasoningEffort,
			@Value("${applylog.llm.timeout}") Duration timeout) {
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(5));
		factory.setReadTimeout(timeout);
		RestClient.Builder builder = RestClient.builder()
			.requestFactory(factory)
			.baseUrl(baseUrl.replaceAll("/+$", ""));
		if (!apiKey.isBlank()) {
			builder.defaultHeader("Authorization", "Bearer " + apiKey);
		}
		this.http = builder.build();
		this.model = model;
		this.reasoningEffort = reasoningEffort;
	}

	@Override
	public String model() {
		return model;
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record ModelList(List<ModelId> data) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record ModelId(String id) {
	}

	/** GET /models로 서버가 떠 있는지, 쓸 모델이 있는지 본다. 모델을 메모리에 올리지는 않는다. */
	@Override
	public LlmCheck check() {
		ModelList list;
		try {
			list = http.get().uri("/models").retrieve().body(ModelList.class);
		}
		catch (RestClientResponseException e) {
			int code = e.getStatusCode().value();
			return new LlmCheck(false, model, code == 401 || code == 403
					? "LLM 서버가 키를 거절했어요. .env의 LLM_API_KEY를 확인하세요."
					: "LLM 서버가 " + code + " 응답을 줬어요. .env의 LLM_BASE_URL을 확인하세요.");
		}
		catch (RestClientException e) {
			return new LlmCheck(false, model, "LLM 서버에 연결하지 못했어요. Ollama가 켜져 있는지, .env의 LLM_BASE_URL을 확인하세요.");
		}
		boolean found = list != null && list.data() != null
				&& list.data().stream().anyMatch(m -> model.equals(m.id()));
		return found ? new LlmCheck(true, model, model + " 연결됨")
				: new LlmCheck(false, model, "LLM 서버에 " + model + " 모델이 없어요. ollama pull " + model
						+ "을 실행하거나 .env의 LLM_MODEL을 확인하세요.");
	}

	@Override
	public LlmReply chatJson(String system, String user) {
		Map<String, Object> body = new HashMap<>();
		body.put("model", model);
		body.put("temperature", 0);
		body.put("stream", false);
		body.put("response_format", Map.of("type", "json_object"));
		body.put("messages",
				List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user)));
		if (!reasoningEffort.isBlank()) {
			// Qwen3 생각 모드 끄기: Ollama /v1은 "none"을 think=false로 바꾼다 (scripts/check-llm.mjs)
			body.put("reasoning_effort", reasoningEffort);
		}
		ChatResponse res;
		try {
			res = http.post().uri("/chat/completions").body(body).retrieve().body(ChatResponse.class);
		}
		catch (RestClientException e) {
			throw new LlmException("LLM 호출 실패: " + e.getMessage(), e);
		}
		String content = res == null || res.choices() == null || res.choices().isEmpty()
				|| res.choices().get(0).message() == null ? null : res.choices().get(0).message().content();
		if (content == null || content.isBlank()) {
			throw new LlmException("LLM 답이 비었다", null);
		}
		Usage usage = res.usage();
		return new LlmReply(content, usage == null ? null : usage.prompt_tokens(),
				usage == null ? null : usage.completion_tokens());
	}

}
