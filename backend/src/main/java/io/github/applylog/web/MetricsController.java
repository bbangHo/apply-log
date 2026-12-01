package io.github.applylog.web;

import io.github.applylog.progress.Metrics;
import io.github.applylog.progress.MetricsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** docs/api/openapi.yaml의 지표 API */
@RestController
class MetricsController {

	private final MetricsService service;

	private final CurrentUser currentUser;

	MetricsController(MetricsService service, CurrentUser currentUser) {
		this.service = service;
		this.currentUser = currentUser;
	}

	@GetMapping("/api/metrics")
	Metrics metrics() {
		return service.metrics(currentUser.id());
	}

}
