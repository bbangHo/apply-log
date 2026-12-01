package io.github.applylog.web;

import io.github.applylog.mail.MailSync;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 메일함을 주기적으로 읽는다(#10). 현재 사용자를 알아야 해서 web에 둔다(mail은 web에 기대지 않는다).
 * 앱을 켠 뒤 첫 실행도 한 간격 뒤다. 바로 읽으려면 POST /api/mail/sync.
 */
@Component
class ScheduledMailSync {

	private final MailSync sync;

	private final CurrentUser currentUser;

	ScheduledMailSync(MailSync sync, CurrentUser currentUser) {
		this.sync = sync;
		this.currentUser = currentUser;
	}

	// 실패하면 스케줄러가 로그만 남기고 다음 간격에 다시 돈다. 위치를 앞당기지 않아 놓친 메일은 그때 읽는다.
	@Scheduled(fixedDelayString = "${applylog.mail.sync-interval}", initialDelayString = "${applylog.mail.sync-interval}")
	void run() {
		sync.sync(currentUser.id());
	}

}
