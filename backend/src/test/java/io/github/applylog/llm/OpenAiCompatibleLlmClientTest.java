package io.github.applylog.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

// 가짜 OpenAI 호환 서버(JDK HttpServer)에 실제 HTTP로 붙어 요청 모양과 응답 읽기를 본다. 실제 모델은 부르지 않는다.
class OpenAiCompatibleLlmClientTest {

	HttpServer server;

	final AtomicReference<String> requestBody = new AtomicReference<>();

	final AtomicReference<String> authorization = new AtomicReference<>();

	OpenAiCompatibleLlmClient serve(int status, String response, String apiKey, String reasoningEffort)
			throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/chat/completions", ex -> {
			requestBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			authorization.set(ex.getRequestHeaders().getFirst("Authorization"));
			byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(status, bytes.length);
			ex.getResponseBody().write(bytes);
			ex.close();
		});
		server.start();
		String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/";
		return new OpenAiCompatibleLlmClient(url, "qwen3:8b", apiKey, reasoningEffort, Duration.ofSeconds(5));
	}

	@AfterEach
	void stop() {
		if (server != null) {
			server.stop(0);
		}
	}

	@Test
	void 답과_토큰_수를_읽는다() throws IOException {
		LlmClient client = serve(200, """
				{"id":"x","model":"qwen3:8b","choices":[{"index":0,"message":{"role":"assistant","content":"{\\"a\\":1}"}}],
				 "usage":{"prompt_tokens":120,"completion_tokens":8,"total_tokens":128}}""", "", "none");

		assertThat(client.chatJson("시스템", "사용자")).isEqualTo(new LlmReply("{\"a\":1}", 120, 8));
		assertThat(requestBody.get()).contains("\"model\":\"qwen3:8b\"", "\"reasoning_effort\":\"none\"",
				"\"json_object\"", "\"content\":\"시스템\"", "\"content\":\"사용자\"");
		assertThat(authorization.get()).isNull();
	}

	@Test
	void 키가_있으면_Bearer로_보내고_reasoning_effort가_비면_보내지_않는다() throws IOException {
		LlmClient client = serve(200, "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}", "sk-test", "");

		assertThat(client.chatJson("s", "u")).isEqualTo(new LlmReply("{}", null, null));
		assertThat(authorization.get()).isEqualTo("Bearer sk-test");
		assertThat(requestBody.get()).doesNotContain("reasoning_effort");
	}

	@Test
	void HTTP_오류나_빈_답은_LlmException() throws IOException {
		assertThatThrownBy(() -> serve(500, "{\"error\":\"model not found\"}", "", "none").chatJson("s", "u"))
			.isInstanceOf(LlmException.class);
		stop();
		server = null;
		assertThatThrownBy(() -> serve(200, "{\"choices\":[]}", "", "none").chatJson("s", "u"))
			.isInstanceOf(LlmException.class);
	}

	OpenAiCompatibleLlmClient models(int status, String response) throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/models", ex -> {
			byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(status, bytes.length);
			ex.getResponseBody().write(bytes);
			ex.close();
		});
		server.start();
		String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
		return new OpenAiCompatibleLlmClient(url, "qwen3:8b", "", "none", Duration.ofSeconds(5));
	}

	@Test // BR-SET-01
	void 연결_확인은_모델이_있는지_본다() throws IOException {
		assertThat(models(200, "{\"data\":[{\"id\":\"qwen3:8b\"}]}").check().ok()).isTrue();
		stop();
		server = null;

		LlmCheck missing = models(200, "{\"data\":[{\"id\":\"llama3\"}]}").check();
		assertThat(missing.ok()).isFalse();
		assertThat(missing.detail()).contains("LLM_MODEL", "ollama pull qwen3:8b");
	}

	@Test // BR-SET-01
	void 연결_확인_실패는_고칠_env_항목을_알린다() throws IOException {
		assertThat(models(401, "{}").check().detail()).contains("LLM_API_KEY");
		stop();
		server = null;

		LlmClient down = new OpenAiCompatibleLlmClient("http://127.0.0.1:1/v1", "qwen3:8b", "", "none",
				Duration.ofSeconds(2));
		assertThat(down.check().ok()).isFalse();
		assertThat(down.check().detail()).contains("LLM_BASE_URL");
	}

}
