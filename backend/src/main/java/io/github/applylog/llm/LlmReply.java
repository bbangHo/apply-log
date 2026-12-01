package io.github.applylog.llm;

/** LLM 답. 토큰 수는 서버가 알려 주지 않으면 null이다. */
public record LlmReply(String content, Integer inputTokens, Integer outputTokens) {
}
