package io.github.applylog.web;

import io.github.applylog.mail.MailSync;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** docs/api/openapi.yaml의 메일 API */
@RestController
class MailController {

	private final MailSync sync;

	private final CurrentUser currentUser;

	MailController(MailSync sync, CurrentUser currentUser) {
		this.sync = sync;
		this.currentUser = currentUser;
	}

	@PostMapping("/api/mail/sync")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void sync() {
		sync.sync(currentUser.id());
	}

}
