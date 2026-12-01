package io.github.applylog.web;

import io.github.applylog.posting.NewPosting;
import io.github.applylog.posting.PostingDraft;
import io.github.applylog.posting.PostingService;
import io.github.applylog.progress.Application;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** docs/api/openapi.yaml의 공고 붙여넣기 API. */
@RestController
class PostingController {

	record PostingText(String rawText) {
	}

	private final PostingService service;

	private final CurrentUser currentUser;

	PostingController(PostingService service, CurrentUser currentUser) {
		this.service = service;
		this.currentUser = currentUser;
	}

	@PostMapping("/api/postings/parse")
	PostingDraft parse(@RequestBody PostingText input) {
		return service.parse(currentUser.id(), input.rawText());
	}

	@PostMapping("/api/postings")
	@ResponseStatus(HttpStatus.CREATED)
	Application save(@RequestBody NewPosting input) {
		return service.save(currentUser.id(), input);
	}

}
