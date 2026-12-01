package io.github.applylog.mail;

import java.util.List;

import org.springframework.stereotype.Service;

/** 메일함에서 읽은 메일을 하나씩 처리한다. 메일마다 따로 커밋해, 한 통이 실패해도 앞서 처리한 메일은 남는다. */
@Service
public class MailSync {

	private final List<MailSource> sources;

	private final MailProcessor processor;

	/** @param sources 실행 환경은 IMAP 하나, 테스트는 가짜 메일함이 더해진다. */
	public MailSync(List<MailSource> sources, MailProcessor processor) {
		this.sources = sources;
		this.processor = processor;
	}

	// 주기 동기화와 수동 동기화가 겹치면 이어 읽기 위치를 서로 덮어쓰므로 한 번에 하나만 돈다.
	public synchronized void sync(long userId) {
		for (MailSource source : sources) {
			source.read(userId, mail -> processor.process(userId, mail));
		}
	}

}
