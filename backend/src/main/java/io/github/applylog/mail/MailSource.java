package io.github.applylog.mail;

import java.util.List;

/**
 * 채용 라벨 메일을 읽어 오는 곳. IMAP 구현은 #10, 테스트는 가짜 메일함을 쓴다.
 * 이미 읽은 메일을 다시 돌려줘도 된다. 중복은 Message-ID로 걸러진다 (BR-MAIL-06).
 */
public interface MailSource {

	List<Mail> fetch(long userId);

}
