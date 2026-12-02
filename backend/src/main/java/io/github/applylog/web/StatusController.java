package io.github.applylog.web;

import io.github.applylog.llm.LlmCheck;
import io.github.applylog.llm.LlmClient;
import io.github.applylog.mail.MailCheck;
import io.github.applylog.mail.MailSync;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** docs/api/openapi.yaml의 연결 상태·동기화 진행 API (BR-SET-01). 첫 실행·설정 화면이 쓴다. */
@RestController
class StatusController {

	record Status(LlmCheck llm, MailCheck gmail) {
	}

	private final LlmClient llm;

	private final MailSync sync;

	StatusController(LlmClient llm, MailSync sync) {
		this.llm = llm;
		this.sync = sync;
	}

	/** LLM 서버와 Gmail에 실제로 붙어 본다. 몇 초 걸릴 수 있어 화면을 열 때와 "다시 확인"에만 부른다. */
	@GetMapping("/api/status")
	Status status() {
		return new Status(llm.check(), sync.check());
	}

	/** 동기화 진행 상황. 동기화 중에도 바로 답한다. */
	@GetMapping("/api/mail/sync")
	MailSync.SyncState syncState() {
		return sync.state();
	}

}
