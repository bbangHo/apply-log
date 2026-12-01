package io.github.applylog.mail;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

	private final LlmMailClassifier classifier;

	private final int matchBodyChars;

	/** @param matchBodyChars 매칭에 쓰는 본문 앞부분 글자 수 (BR-MAIL-07) */
	MailProcessor(JdbcClient db, ApplicationService applications, LlmMailClassifier classifier,
			@Value("${applylog.mail.match-body-chars}") int matchBodyChars) {
		this.db = db;
		this.applications = applications;
		this.classifier = classifier;
		this.matchBodyChars = matchBodyChars;
	}

	@Transactional
	public void process(long userId, Mail mail) {
		Optional<MailCategory> category = KeywordRules.classify(mail.subject(), mail.body());
		Optional<Long> inserted = db.sql("""
				INSERT INTO mail_events (user_id, message_id, from_address, from_name, subject, body_text, received_at,
				                         category, confidence, classified_by, status)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')
				ON CONFLICT (user_id, message_id) DO NOTHING RETURNING id""")
			.params(userId, mail.messageId(), mail.fromAddress(), mail.fromName(), mail.subject(), mail.body(), mail.receivedAt(),
					category.map(Enum::name).orElse(null), category.isPresent() ? 1.0 : null, // BR-MAIL-02
					category.isPresent() ? "RULE" : null)
			.query(Long.class)
			.optional();
		if (inserted.isEmpty()) {
			return; // BR-MAIL-06: 이미 처리한 Message-ID
		}
		long mailId = inserted.get();
		if (category.isEmpty()) {
			// BR-MAIL-02: 규칙으로 못 정한 메일만 LLM으로. 실패·답이 이상하면 분류 없이 확인함
			Optional<LlmMailClassifier.Classification> byLlm = classifier.classify(userId, mailId, mail);
			if (byLlm.isEmpty()) {
				setStatus(mailId, "IN_REVIEW", null);
				return;
			}
			db.sql("UPDATE mail_events SET category = ?, confidence = ?, classified_by = 'LLM' WHERE id = ?")
				.params(byLlm.get().category().name(), byLlm.get().confidence(), mailId)
				.update();
			if (!byLlm.get().confident()) {
				setStatus(mailId, "IN_REVIEW", null); // BR-MAIL-03: 0.80 미만
				return;
			}
			category = Optional.of(byLlm.get().category());
		}
		if (category.get() == MailCategory.IRRELEVANT) {
			setStatus(mailId, "IGNORED", null); // BR-MAIL-04: 매칭보다 먼저
			return;
		}
		List<Application> named = match(userId, mail);
		List<Application> matched = named.stream().filter(a -> !a.outcome().closed()).toList();
		// 2026-12-01 확정: 종료된 지원까지 회사 이름이 걸리면 새로 만들지 않는다 (BR-PRG-03, 같은 회사 재지원일 수 있음)
		if (named.isEmpty() && category.get() == MailCategory.RECEIVED) {
			Optional<String> company = companyName(mail);
			if (company.isPresent()) {
				long created = applications.registerFromMail(userId, company.get(), mailId).id(); // BR-MAIL-05
				setStatus(mailId, "APPLIED", created);
				return;
			}
		}
		if (matched.size() != 1) {
			setStatus(mailId, "IN_REVIEW", null); // 두 건 이상(BR-MAIL-07), 0건이고 새로 못 만듦(BR-MAIL-05)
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

	/** BR-MAIL-07: 제목, 본문 앞부분, 발신자 표시 이름에 회사 이름이 들어 있는 지원. 종료된 지원도 돌려주니 부르는 쪽이 거른다. */
	List<Application> match(long userId, Mail mail) {
		String head = mail.body().substring(0, Math.min(mail.body().length(), matchBodyChars));
		String text = normalize(mail.subject() + "\n" + head + "\n" + mail.fromName());
		return applications.list(userId).stream()
			.filter(a -> {
				String name = normalize(a.companyName());
				return !name.isEmpty() && text.contains(name); // "(주)"뿐인 이름이 모든 메일에 걸리지 않게
			})
			.toList();
	}

	/**
	 * 새 지원의 회사 이름: 제목 첫 [대괄호] 안, 없으면 발신자 표시 이름에서 뒤쪽 부서 표기를 뺀 것. 못 찾으면 빈 값(확인함).
	 * shortcut: "[안내]"처럼 회사가 아닌 말머리도 회사 이름이 된다. 틀리면 되돌리기 → 지원 삭제. 실제 지원접수 메일 형태를 모으면 다시 본다.
	 */
	static Optional<String> companyName(Mail mail) {
		Matcher bracket = BRACKET.matcher(mail.subject());
		String name = bracket.find() ? bracket.group(1) : TEAM_SUFFIX.matcher(mail.fromName()).replaceFirst("");
		return Optional.of(name.strip()).filter(n -> !normalize(n).isEmpty());
	}

	private static final Pattern BRACKET = Pattern.compile("\\[([^\\]]+)]");

	private static final Pattern TEAM_SUFFIX = Pattern.compile("\\s*(채용\\s*담당자|채용팀|인사팀|채용|HR|Recruit(ing|ment)?)(\\s*(팀|team))?\\s*$",
			Pattern.CASE_INSENSITIVE);

	static String normalize(String s) {
		return s.replaceAll("\\s+", "").replace("(주)", "").replace("주식회사", "");
	}

	private void setStatus(long mailId, String status, Long applicationId) {
		db.sql("UPDATE mail_events SET status = ?, application_id = ? WHERE id = ?")
			.params(status, applicationId, mailId)
			.update();
	}

}
