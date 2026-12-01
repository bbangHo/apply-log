package io.github.applylog.mail;

import java.util.List;

import org.springframework.stereotype.Service;

/** 메일함에서 읽은 메일을 하나씩 처리한다. 메일마다 따로 커밋해, 한 통이 실패해도 앞서 처리한 메일은 남는다. */
@Service
public class MailSync {

	private final List<MailSource> sources;

	private final MailProcessor processor;

	/** @param sources 지금은 테스트의 가짜 메일함뿐이다. IMAP(#10)이 생기기 전 실행 환경에서는 비어 있다. */
	public MailSync(List<MailSource> sources, MailProcessor processor) {
		this.sources = sources;
		this.processor = processor;
	}

	public void sync(long userId) {
		for (MailSource source : sources) {
			for (Mail mail : source.fetch(userId)) {
				processor.process(userId, mail);
			}
		}
	}

}
