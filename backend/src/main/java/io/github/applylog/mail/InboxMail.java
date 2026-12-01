package io.github.applylog.mail;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import io.github.applylog.progress.Application;
import io.github.applylog.progress.MailCategory;

/**
 * 확인함 메일 하나.
 * @param category 앱이 추측한 분류. 못 정했으면 null
 * @param confidence 확신도. 분류가 없으면 null
 * @param candidates 회사 이름이 걸린 지원 (BR-MAIL-07, 종료된 지원 포함). 없으면 빈 목록
 */
public record InboxMail(long id, String subject, OffsetDateTime receivedAt, MailCategory category,
		BigDecimal confidence, List<Application> candidates) {
}
