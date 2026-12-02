package io.github.applylog.web;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;

import io.github.applylog.llm.LlmCheck;
import io.github.applylog.llm.LlmClient;
import io.github.applylog.mail.MailCheck;
import io.github.applylog.mail.MailSync;
import io.github.applylog.posting.PostingJob;
import io.github.applylog.posting.PostingJobs;
import io.github.applylog.posting.PostingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

// 공고 분석 작업·연결 상태 API의 HTTP 연결만 본다. 판정은 posting·mail·llm 테스트가 맡는다. 계약: docs/api/openapi.yaml
@WebMvcTest({ PostingController.class, StatusController.class })
class PostingJobControllerTest {

	static final long ME = 42;

	static final PostingJob ANALYZING = new PostingJob(5, "https://careers.example.com/1", PostingJob.Status.ANALYZING,
			null, null, OffsetDateTime.now());

	@Autowired
	MockMvc mvc;

	@MockitoBean
	PostingService postings;

	@MockitoBean
	PostingJobs jobs;

	@MockitoBean
	LlmClient llm;

	@MockitoBean
	MailSync sync;

	@MockitoBean
	CurrentUser currentUser;

	@BeforeEach
	void me() {
		given(currentUser.id()).willReturn(ME);
	}

	@Test // BR-PST-02
	void 추가하면_기다리지_않고_202와_분석_중_작업() throws Exception {
		given(jobs.start(ME, "https://careers.example.com/1", null)).willReturn(ANALYZING);

		mvc.perform(post("/api/posting-jobs").contentType(MediaType.APPLICATION_JSON)
			.content("{\"url\":\"https://careers.example.com/1\"}"))
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("ANALYZING"))
			.andExpect(jsonPath("$.url").value("https://careers.example.com/1"));
	}

	@Test
	void 링크가_http가_아니면_400() throws Exception {
		given(jobs.start(anyLong(), anyString(), isNull())).willThrow(new IllegalArgumentException("http만"));

		mvc.perform(post("/api/posting-jobs").contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"ftp://x\"}"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void 목록_공고_글_다시_넣기_지우기() throws Exception {
		given(jobs.list(ME)).willReturn(List.of(ANALYZING));
		given(jobs.supplyText(ME, 5, "공고 글")).willReturn(ANALYZING);

		mvc.perform(get("/api/posting-jobs")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(5));
		mvc.perform(post("/api/posting-jobs/5/text").contentType(MediaType.APPLICATION_JSON)
			.content("{\"rawText\":\"공고 글\"}")).andExpect(status().isAccepted());
		mvc.perform(delete("/api/posting-jobs/5")).andExpect(status().isNoContent());
		verify(jobs).dismiss(ME, 5);
	}

	@Test // BR-SET-01
	void 연결_상태와_동기화_진행() throws Exception {
		given(llm.check()).willReturn(new LlmCheck(true, "qwen3:8b", "qwen3:8b 연결됨"));
		given(sync.check()).willReturn(new MailCheck(true, false, "Gmail 로그인에 실패했어요. .env의 GMAIL_APP_PASSWORD를 확인하세요."));
		given(sync.state()).willReturn(new MailSync.SyncState(true, 12, 24, null, null));

		mvc.perform(get("/api/status"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.llm.ok").value(true))
			.andExpect(jsonPath("$.gmail.ok").value(false))
			.andExpect(jsonPath("$.gmail.detail").value(org.hamcrest.Matchers.containsString("GMAIL_APP_PASSWORD")));
		mvc.perform(get("/api/mail/sync"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.processed").value(12))
			.andExpect(jsonPath("$.total").value(24));
	}

}
