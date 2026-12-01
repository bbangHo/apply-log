package io.github.applylog.mail;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 테스트용 가짜 메일함. IMAP처럼 넣어 둔 메일을 매번 전부 돌려준다(다시 읽기는 BR-MAIL-06이 걸러야 한다). */
public class FakeMailSource implements MailSource {

	private final List<Mail> mails = new ArrayList<>();

	/** 지어낸 메일을 넣는다. Message-ID는 새로 만든다. */
	public Mail put(String fromName, String subject, String body) {
		Mail mail = new Mail("<" + UUID.randomUUID() + "@test>", "hr@example.com", fromName, subject, body,
				OffsetDateTime.now());
		mails.add(mail);
		return mail;
	}

	@Override
	public List<Mail> fetch(long userId) {
		return List.copyOf(mails);
	}

}
