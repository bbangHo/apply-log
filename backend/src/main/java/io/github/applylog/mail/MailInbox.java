package io.github.applylog.mail;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;

import io.github.applylog.progress.Application;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.MailCategory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 확인함: 처리 상태가 IN_REVIEW인 메일을 사용자가 반영하거나 넘긴다.
 * 오류: 메일·지원 없음(다른 사용자 것 포함) NoSuchElementException, 입력 오류 IllegalArgumentException,
 * 확인함에 없는 메일 IllegalStateException.
 */
@Service
@Transactional
public class MailInbox {

	private record Stored(long id, Mail mail, MailCategory category, BigDecimal confidence, String status) {
	}

	private static final String SELECT = """
			SELECT id, message_id, from_address, from_name, subject, body_text, received_at, category, confidence, status
			FROM mail_events WHERE user_id = ?""";

	private static final RowMapper<Stored> STORED = (rs, i) -> new Stored(rs.getLong("id"),
			new Mail(rs.getString("message_id"), rs.getString("from_address"), rs.getString("from_name"),
					rs.getString("subject"), rs.getString("body_text"),
					rs.getObject("received_at", OffsetDateTime.class)),
			rs.getString("category") == null ? null : MailCategory.valueOf(rs.getString("category")),
			rs.getBigDecimal("confidence"), rs.getString("status"));

	private final JdbcClient db;

	private final MailProcessor processor;

	private final ApplicationService applications;

	MailInbox(JdbcClient db, MailProcessor processor, ApplicationService applications) {
		this.db = db;
		this.processor = processor;
		this.applications = applications;
	}

	/** 후보 지원은 지금 지원 목록으로 다시 매칭한다. 메일을 받은 뒤 지원을 등록했어도 후보에 나온다. */
	@Transactional(readOnly = true)
	public List<InboxMail> list(long userId) {
		return db.sql(SELECT + " AND status = 'IN_REVIEW' ORDER BY received_at DESC, id DESC")
			.param(userId)
			.query(STORED)
			.list()
			.stream()
			.map(m -> new InboxMail(m.id(), m.mail().subject(), m.mail().receivedAt(), m.category(), m.confidence(),
					processor.match(userId, m.mail())))
			.toList();
	}

	/** 사용자가 고른 지원·분류로 반영한다. 이력 출처는 메일, 처리 상태는 RESOLVED, 분류는 사용자 것으로 바꾼다. */
	public Application resolve(long userId, long mailId, Long applicationId, MailCategory category) {
		if (applicationId == null || category == null) {
			throw new IllegalArgumentException("지원과 분류를 골라야 한다");
		}
		Stored m = inReview(userId, mailId);
		Integer round = category == MailCategory.INTERVIEW
				? KeywordRules.interviewRound(m.mail().subject(), m.mail().body()) : null;
		Application result = applications.resolveMail(userId, applicationId, mailId, category, round);
		// 앱의 추측과 다른 분류를 고르면 틀린 분류로 표시한다 (정확도 측정용). SET의 오른쪽은 바꾸기 전 값을 본다.
		db.sql("""
				UPDATE mail_events SET status = 'RESOLVED', application_id = ?,
				       misclassified = misclassified OR (category IS NOT NULL AND category <> ?),
				       category = ?, confidence = 1.0, classified_by = 'USER'
				WHERE id = ?""")
			.params(applicationId, category.name(), category.name(), mailId)
			.update();
		return result;
	}

	/** 반영하지 않고 무시한다. */
	public void skip(long userId, long mailId) {
		inReview(userId, mailId);
		db.sql("UPDATE mail_events SET status = 'IGNORED' WHERE id = ?").param(mailId).update();
	}

	private Stored inReview(long userId, long mailId) {
		Stored m = db.sql(SELECT + " AND id = ? FOR UPDATE") // 같은 메일을 두 번 반영하지 않게
			.params(userId, mailId)
			.query(STORED)
			.optional()
			.orElseThrow(() -> new NoSuchElementException("메일 없음: " + mailId));
		if (!m.status().equals("IN_REVIEW")) {
			throw new IllegalStateException("확인함에 없는 메일이다");
		}
		return m;
	}

}
