package io.github.applylog.mail;

import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * 메일함에서 읽은 메일 하나.
 * @param fromName 발신자 표시 이름. 매칭에 쓴다 (BR-MAIL-07). 확인함 후보를 다시 계산하려고 저장한다. 없으면 빈 문자열
 */
public record Mail(String messageId, String fromAddress, String fromName, String subject, String body,
		OffsetDateTime receivedAt) {

	public Mail {
		Objects.requireNonNull(messageId, "messageId"); // 중복 판정의 기준이라 없으면 받지 않는다 (BR-MAIL-06)
		Objects.requireNonNull(receivedAt, "receivedAt");
		fromAddress = Objects.requireNonNullElse(fromAddress, "");
		fromName = Objects.requireNonNullElse(fromName, "");
		subject = Objects.requireNonNullElse(subject, "");
		body = Objects.requireNonNullElse(body, "");
	}

}
