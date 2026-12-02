package io.github.applylog.llm;

/**
 * LLM 연결 확인 결과 (BR-SET-01).
 * @param detail 화면에 그대로 보여 줄 문장. 실패면 고칠 .env 항목 이름을 넣는다
 */
public record LlmCheck(boolean ok, String model, String detail) {
}
