package io.github.applylog.web;

import java.util.List;

import io.github.applylog.posting.NewPosting;
import io.github.applylog.posting.PostingDraft;
import io.github.applylog.posting.PostingJob;
import io.github.applylog.posting.PostingJobs;
import io.github.applylog.posting.PostingService;
import io.github.applylog.progress.Application;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** docs/api/openapi.yaml의 공고 붙여넣기·공고 분석 작업 API. */
@RestController
class PostingController {

	record PostingText(String rawText) {
	}

	record JobRequest(String url, String rawText) {
	}

	private final PostingService service;

	private final PostingJobs jobs;

	private final CurrentUser currentUser;

	PostingController(PostingService service, PostingJobs jobs, CurrentUser currentUser) {
		this.service = service;
		this.jobs = jobs;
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

	@PostMapping("/api/posting-jobs")
	@ResponseStatus(HttpStatus.ACCEPTED)
	PostingJob start(@RequestBody JobRequest input) {
		return jobs.start(currentUser.id(), input.url(), input.rawText());
	}

	@GetMapping("/api/posting-jobs")
	List<PostingJob> list() {
		return jobs.list(currentUser.id());
	}

	@PostMapping("/api/posting-jobs/{id}/text")
	@ResponseStatus(HttpStatus.ACCEPTED)
	PostingJob supplyText(@PathVariable long id, @RequestBody PostingText input) {
		return jobs.supplyText(currentUser.id(), id, input.rawText());
	}

	@DeleteMapping("/api/posting-jobs/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void dismiss(@PathVariable long id) {
		jobs.dismiss(currentUser.id(), id);
	}

}
