package io.github.applylog.progress;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 자동 반영 지표의 정의가 있는 유일한 곳 (#15). */
@Service
public class MetricsService {

	private final JdbcClient db;

	MetricsService(JdbcClient db) {
		this.db = db;
	}

	@Transactional(readOnly = true)
	public Metrics metrics(long userId) {
		return db.sql("""
				SELECT
				  -- 자동 반영률: 단계 이력 전체(되돌린 이력 포함) 중 출처가 메일인 이력
				  count(*) FILTER (WHERE s.source = 'MAIL') AS mail_changes,
				  count(*) AS all_changes,
				  -- 분류 정확도: 메일로 단계를 바꾼 메일 중 틀린 분류로 표시되지 않은 메일 (BR-PRG-09 되돌리기가 표시한다)
				  count(DISTINCT m.id) FILTER (WHERE NOT m.misclassified) AS correct_mails,
				  count(DISTINCT m.id) AS applied_mails
				FROM stage_changes s
				JOIN applications a ON a.id = s.application_id
				LEFT JOIN mail_events m ON m.id = s.mail_event_id AND s.source = 'MAIL'
				WHERE a.user_id = ?""")
			.param(userId)
			.query((rs, i) -> new Metrics(Metrics.Ratio.of(rs.getLong("mail_changes"), rs.getLong("all_changes")),
					Metrics.Ratio.of(rs.getLong("correct_mails"), rs.getLong("applied_mails"))))
			.single();
	}

}
