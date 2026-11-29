package io.github.applylog.web;

import java.util.List;

import io.github.applylog.progress.Application;
import io.github.applylog.progress.ApplicationInfo;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.NewApplication;
import io.github.applylog.progress.ProgressChange;
import io.github.applylog.progress.RevertChoice;
import io.github.applylog.progress.RevertResult;
import io.github.applylog.progress.StageChange;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** docs/api/openapi.yaml의 지원 API. 판정은 모두 ApplicationService가 한다. */
@RestController
class ApplicationController {

	record RevertRequest(RevertChoice choice) {
	}

	private final ApplicationService service;

	private final CurrentUser currentUser;

	ApplicationController(ApplicationService service, CurrentUser currentUser) {
		this.service = service;
		this.currentUser = currentUser;
	}

	@GetMapping("/api/applications")
	List<Application> list() {
		return service.list(currentUser.id());
	}

	@PostMapping("/api/applications")
	@ResponseStatus(HttpStatus.CREATED)
	Application register(@RequestBody NewApplication input) {
		return service.register(currentUser.id(), input);
	}

	@PutMapping("/api/applications/{id}")
	Application updateInfo(@PathVariable long id, @RequestBody ApplicationInfo info) {
		return service.updateInfo(currentUser.id(), id, info);
	}

	@DeleteMapping("/api/applications/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable long id) {
		service.delete(currentUser.id(), id);
	}

	@PutMapping("/api/applications/{id}/progress")
	Application changeProgress(@PathVariable long id, @RequestBody ProgressChange progress) {
		return service.changeProgress(currentUser.id(), id, progress);
	}

	@GetMapping("/api/applications/{id}/stage-changes")
	List<StageChange> stageChanges(@PathVariable long id) {
		return service.stageChanges(currentUser.id(), id);
	}

	@PostMapping("/api/stage-changes/{id}/revert")
	RevertResult revert(@PathVariable long id, @RequestBody(required = false) RevertRequest request) {
		return service.revert(currentUser.id(), id, request == null ? null : request.choice());
	}

}
