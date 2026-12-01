package io.github.applylog.llm;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * LLM을 부르고 호출마다 기록을 남긴다 (BR-LLM-01). 보낸 원문과 받은 답의 원문은 기록하지 않는다.
 * 메일 분류·공고 파싱 모두 이 클래스로 부른다.
 */
@Service
public class LlmService {

	private final LlmClient client;

	private final JdbcClient db;

	public LlmService(LlmClient client, JdbcClient db) {
		this.client = client;
		this.db = db;
	}

	/**
	 * @param mailEventId 메일 분류일 때 대상 메일, 아니면 null
	 * @return 답 (JSON 객체 문자열)
	 * @throws LlmException 호출 실패. 실패도 기록한 뒤 던진다
	 */
	public String askJson(long userId, LlmPurpose purpose, Long mailEventId, String system, String user) {
		long start = System.nanoTime();
		LlmReply reply = null;
		try {
			reply = client.chatJson(system, user);
			return reply.content();
		}
		catch (RuntimeException e) {
			throw e instanceof LlmException llm ? llm : new LlmException("LLM 호출 실패: " + e.getMessage(), e);
		}
		finally {
			record(userId, purpose, mailEventId, reply, (System.nanoTime() - start) / 1_000_000);
		}
	}

	private void record(long userId, LlmPurpose purpose, Long mailEventId, LlmReply reply, long durationMs) {
		db.sql("""
				INSERT INTO llm_calls (user_id, purpose, model, input_tokens, output_tokens, duration_ms, succeeded, mail_event_id)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
			.params(userId, purpose.name(), client.model(), reply == null ? null : reply.inputTokens(),
					reply == null ? null : reply.outputTokens(), durationMs, reply != null, mailEventId)
			.update();
	}

}
