package io.github.applylog.mail;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * 채용 라벨 메일을 읽어 오는 곳. 실행 환경은 IMAP(ImapMailSource), 테스트는 가짜 메일함을 쓴다.
 * 이미 읽은 메일을 다시 넘겨도 된다. 중복은 Message-ID로 걸러진다 (BR-MAIL-06).
 */
public interface MailSource {

	/**
	 * 새 메일을 하나씩 handler에 넘긴다. handler가 예외를 던지면 거기서 멈추고 예외를 그대로 던진다.
	 * 그 메일은 다음에 다시 읽는다(실패한 메일을 건너뛰지 않는다).
	 */
	void read(long userId, Consumer<Mail> handler);

	/** read와 같다. 읽기 전에 새 메일 수를 알면 onTotal에 한 번 알린다(진행률). */
	default void read(long userId, IntConsumer onTotal, Consumer<Mail> handler) {
		read(userId, handler);
	}

	/** 연결 확인 (BR-SET-01). 실제 메일함이 아니면(테스트용 가짜) 빈 값 */
	default Optional<MailCheck> check() {
		return Optional.empty();
	}

}
