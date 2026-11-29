package io.github.applylog.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

// BR-USR-02 (docs/규칙.md:21): 사용자를 지우면 그 사용자의 모든 데이터가 함께 지워진다.
// 삭제 규칙: docs/스키마-초안.md "삭제 규칙"
class UserDeletionTest {

	@Test
	void BR_USR_02_사용자를_지우면_모든_데이터가_지워지고_남의_데이터는_남는다() {
		assumeTrue(TestDb.dockerAvailable(), "Docker가 없어 DB 테스트를 건너뛴다");
		JdbcClient db = TestDb.jdbc();
		ApplicationService service = new ApplicationService(db);
		long gone = TestDb.newUser();
		long kept = TestDb.newUser();
		java.util.Map<Long, Long> appOf = new java.util.HashMap<>();
		for (long user : new long[] { gone, kept }) {
			Application app = service.register(user,
					new NewApplication("회사", "공고", "https://example.com", LocalDate.of(2026, 12, 1), Stage.APPLIED));
			appOf.put(user, app.id());
			service.applyMail(user, app.id(), TestDb.newMailEvent(user), MailCategory.DOCUMENT_PASSED, null);
			db.sql("INSERT INTO mail_sync_state (user_id, uid_validity, last_uid) VALUES (?, 1, 1)").param(user).update();
			long mailId = TestDb.newMailEvent(user);
			db.sql("""
					INSERT INTO llm_calls (user_id, purpose, model, duration_ms, succeeded, mail_event_id)
					VALUES (?, 'MAIL_CLASSIFY', 'm', 10, true, ?)""").params(user, mailId).update();
			long question = db.sql(
					"INSERT INTO cover_letter_questions (application_id, position, question) VALUES (?, 1, 'q') RETURNING id")
				.param(app.id()).query(Long.class).single();
			db.sql("INSERT INTO answer_versions (question_id, version, content) VALUES (?, 1, 'a')").param(question).update();
		}

		db.sql("DELETE FROM users WHERE id = ?").param(gone).update();

		assertThat(counts(db, gone, appOf.get(gone))).containsOnly(0);
		assertThat(counts(db, kept, appOf.get(kept))).doesNotContain(0);
	}

	private static Integer[] counts(JdbcClient db, long user, long app) {
		String[] sqls = {
				"SELECT count(*) FROM users WHERE id = ?",
				"SELECT count(*) FROM companies WHERE user_id = ?",
				"SELECT count(*) FROM postings WHERE user_id = ?",
				"SELECT count(*) FROM applications WHERE user_id = ?",
				"SELECT count(*) FROM mail_events WHERE user_id = ?",
				"SELECT count(*) FROM mail_sync_state WHERE user_id = ?",
				"SELECT count(*) FROM llm_calls WHERE user_id = ?",
				// 하위 테이블은 user_id가 없어 지원 id로 센다
				"SELECT count(*) FROM stage_changes WHERE application_id = ?",
				"SELECT count(*) FROM cover_letter_questions WHERE application_id = ?",
				"SELECT count(*) FROM answer_versions v JOIN cover_letter_questions q ON q.id = v.question_id"
						+ " WHERE q.application_id = ?" };
		Integer[] out = new Integer[sqls.length];
		for (int i = 0; i < sqls.length; i++) {
			out[i] = db.sql(sqls[i]).param(i < 7 ? user : app).query(Integer.class).single();
		}
		return out;
	}

}
