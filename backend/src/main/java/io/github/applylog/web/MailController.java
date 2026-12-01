package io.github.applylog.web;

import java.util.List;

import io.github.applylog.mail.InboxMail;
import io.github.applylog.mail.MailInbox;
import io.github.applylog.mail.MailSync;
import io.github.applylog.progress.Application;
import io.github.applylog.progress.MailCategory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** docs/api/openapi.yaml의 메일·확인함 API */
@RestController
class MailController {

	record ResolveRequest(Long applicationId, MailCategory category) {
	}

	private final MailSync sync;

	private final MailInbox inbox;

	private final CurrentUser currentUser;

	MailController(MailSync sync, MailInbox inbox, CurrentUser currentUser) {
		this.sync = sync;
		this.inbox = inbox;
		this.currentUser = currentUser;
	}

	@PostMapping("/api/mail/sync")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void sync() {
		sync.sync(currentUser.id());
	}

	@GetMapping("/api/inbox")
	List<InboxMail> inbox() {
		return inbox.list(currentUser.id());
	}

	@PostMapping("/api/inbox/{id}/resolve")
	Application resolve(@PathVariable long id, @RequestBody ResolveRequest request) {
		return inbox.resolve(currentUser.id(), id, request.applicationId(), request.category());
	}

	@PostMapping("/api/inbox/{id}/skip")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void skip(@PathVariable long id) {
		inbox.skip(currentUser.id(), id);
	}

}
