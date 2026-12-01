package io.github.applylog.mail;

import java.util.List;
import java.util.Optional;

import io.github.applylog.progress.Application;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.MailCategory;
import io.github.applylog.progress.MailDecision;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 메일 하나를 기록하고, 분류·매칭해 지원에 반영한다. 반영 판정은 ApplicationService.applyMail(MailDecision)이 한다. */
@Service
public class MailProcessor {

	private final JdbcClient db;

	private final ApplicationService applications;

	private final int matchBodyChars;

	/** @param matchBodyChars 매칭에 쓰는 본문 앞부분 글자 수 (BR-MAIL-07) */
	public MailProcessor(JdbcClient db, ApplicationService applications,
			@Value("${applylog.mail.match-body-chars}") int matchBodyChars) {
		this.db = db;
		this.applications = applications;
		this.matchBodyChars = matchBodyChars;
	}

	@Transactional
	public void process(long userId, Mail mail) {
		Optional<MailCategory> category = KeywordRules.classify(mail.subject(), mail.body());
		Optional<Long> inserted = db.sql("""
				INSERT INTO mail_events (user_id, message_id, from_address, subject, body_text, received_at,
				                         category, confidence, classified_by, status)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')
				ON CONFLICT (user_id, message_id) DO NOTHING RETURNING id""")
			.params(userId, mail.messageId(), mail.fromAddress(), mail.subject(), mail.body(), mail.receivedAt(),
					category.map(Enum::name).orElse(null), category.isPresent() ? 1.0 : null, // BR-MAIL-02
					category.isPresent() ? "RULE" : null)
			.query(Long.class)
			.optional();
		if (inserted.isEmpty()) {
			return; // BR-MAIL-06: 이미 처리한 Message-ID
		}
		long mailId = inserted.get();
		if (category.isEmpty()) {
			// shortcut: 규칙으로 못 정한 메일은 바로 확인함. LLM 분류(#9)가 생기면 여기서 부른다.
			setStatus(mailId, "IN_REVIEW", null);
			return;
		}
		if (category.get() == MailCategory.IRRELEVANT) {
			setStatus(mailId, "IGNORED", null); // BR-MAIL-04: 매칭보다 먼저
			return;
		}
		List<Application> matched = match(userId, mail);
		if (matched.size() != 1) {
			// 두 건 이상은 확인함 (BR-MAIL-07). 0건이면 BR-MAIL-05: 지원접수 메일로 새 지원 만들기는 #8, 그 밖은 확인함.
			setStatus(mailId, "IN_REVIEW", null);
			return;
		}
		long applicationId = matched.get(0).id();
		Integer round = category.get() == MailCategory.INTERVIEW
				? KeywordRules.interviewRound(mail.subject(), mail.body()) : null;
		MailDecision decision = applications.applyMail(userId, applicationId, mailId, category.get(), round);
		String status = switch (decision) {
			case MailDecision.Apply a -> "APPLIED";
			case MailDecision.Ignore i -> "IGNORED";
			case MailDecision.Review r -> "IN_REVIEW";
		};
		setStatus(mailId, status, applicationId);
	}

	/** BR-MAIL-07: 제목, 본문 앞부분, 발신자 표시 이름에 진행 중인 지원의 회사 이름이 들어 있는지 본다. */
	private List<Application> match(long userId, Mail mail) {
		String head = mail.body().substring(0, Math.min(mail.body().length(), matchBodyChars));
		String text = normalize(mail.subject() + "\n" + head + "\n" + mail.fromName());
		return applications.list(userId).stream()
			.filter(a -> !a.outcome().closed())
			.filter(a -> {
				String name = normalize(a.companyName());
				return !name.isEmpty() && text.contains(name); // "(주)"뿐인 이름이 모든 메일에 걸리지 않게
			})
			.toList();
	}

	static String normalize(String s) {
		return s.replaceAll("\\s+", "").replace("(주)", "").replace("주식회사", "");
	}

	private void setStatus(long mailId, String status, Long applicationId) {
		db.sql("UPDATE mail_events SET status = ?, application_id = ? WHERE id = ?")
			.params(status, applicationId, mailId)
			.update();
	}

}
