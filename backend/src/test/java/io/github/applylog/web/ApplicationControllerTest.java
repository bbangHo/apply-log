package io.github.applylog.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;

import io.github.applylog.progress.Application;
import io.github.applylog.progress.ApplicationInfo;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.ChangeSource;
import io.github.applylog.progress.NewApplication;
import io.github.applylog.progress.Outcome;
import io.github.applylog.progress.ProgressChange;
import io.github.applylog.progress.RevertResult;
import io.github.applylog.progress.RevertChoice;
import io.github.applylog.progress.Stage;
import io.github.applylog.progress.StageChange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

// HTTP ↔ ApplicationService 연결만 본다. 규칙 판정은 progress 테스트가 맡는다. 계약: docs/api/openapi.yaml
@WebMvcTest(ApplicationController.class)
class ApplicationControllerTest {

	static final long ME = 42;

	static final OffsetDateTime T = OffsetDateTime.of(2026, 11, 29, 10, 0, 0, 0, ZoneOffset.UTC);

	static final Application APP = new Application(7, "카카오", "백엔드", "https://example.com", LocalDate.of(2026, 12, 10),
			Stage.INTERVIEW, 2, Outcome.IN_PROGRESS, T);

	@Autowired
	MockMvc mvc;

	@MockitoBean
	ApplicationService service;

	@MockitoBean
	CurrentUser currentUser;

	@BeforeEach
	void me() {
		given(currentUser.id()).willReturn(ME);
	}

	@Test
	void 목록() throws Exception {
		given(service.list(ME)).willReturn(List.of(APP));

		mvc.perform(get("/api/applications"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].id").value(7))
			.andExpect(jsonPath("$[0].companyName").value("카카오"))
			.andExpect(jsonPath("$[0].postingTitle").value("백엔드"))
			.andExpect(jsonPath("$[0].deadline").value("2026-12-10"))
			.andExpect(jsonPath("$[0].stage").value("INTERVIEW"))
			.andExpect(jsonPath("$[0].round").value(2))
			.andExpect(jsonPath("$[0].outcome").value("IN_PROGRESS"))
			.andExpect(jsonPath("$[0].updatedAt").exists());
	}

	@Test
	void 등록은_201_단계_없이도() throws Exception { // BR-APP-01 docs/규칙.md:10
		given(service.register(ME, new NewApplication("카카오", null, null, null, null))).willReturn(APP);

		mvc.perform(post("/api/applications").contentType(MediaType.APPLICATION_JSON).content("{\"companyName\":\"카카오\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(7));
	}

	@Test
	void 수정() throws Exception {
		given(service.updateInfo(ME, 7, new ApplicationInfo("라인", "서버", null, LocalDate.of(2027, 1, 5)))).willReturn(APP);

		mvc.perform(put("/api/applications/7").contentType(MediaType.APPLICATION_JSON)
			.content("{\"companyName\":\"라인\",\"postingTitle\":\"서버\",\"deadline\":\"2027-01-05\"}"))
			.andExpect(status().isOk());
	}

	@Test
	void 삭제는_204() throws Exception { // BR-APP-03 docs/규칙.md:12
		mvc.perform(delete("/api/applications/7")).andExpect(status().isNoContent());
		verify(service).delete(ME, 7);
	}

	@Test
	void 직접_변경() throws Exception { // BR-PRG-10 docs/규칙.md:59
		given(service.changeProgress(ME, 7, new ProgressChange(Stage.INTERVIEW, 2, Outcome.IN_PROGRESS))).willReturn(APP);

		mvc.perform(put("/api/applications/7/progress").contentType(MediaType.APPLICATION_JSON)
			.content("{\"stage\":\"INTERVIEW\",\"round\":2,\"outcome\":\"IN_PROGRESS\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.round").value(2));
	}

	@Test
	void 직접_변경_결과_없이() throws Exception { // BR-PRG-11 docs/규칙.md:60
		given(service.changeProgress(ME, 7, new ProgressChange(Stage.CODING_TEST, 1, null))).willReturn(APP);

		mvc.perform(put("/api/applications/7/progress").contentType(MediaType.APPLICATION_JSON)
			.content("{\"stage\":\"CODING_TEST\",\"round\":1}"))
			.andExpect(status().isOk());
	}

	@Test
	void 차수가_1보다_작으면_400() throws Exception {
		mvc.perform(put("/api/applications/7/progress").contentType(MediaType.APPLICATION_JSON)
			.content("{\"stage\":\"INTERVIEW\",\"round\":0,\"outcome\":\"IN_PROGRESS\"}"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void 단계_이력() throws Exception {
		given(service.stageChanges(ME, 7)).willReturn(List.of(
				new StageChange(1, Stage.APPLIED, 1, Outcome.IN_PROGRESS, ChangeSource.MANUAL, null, null, null, T),
				new StageChange(2, Stage.INTERVIEW, 2, Outcome.IN_PROGRESS, ChangeSource.MAIL, 9L, "면접 일정 안내", T,
						T)));

		mvc.perform(get("/api/applications/7/stage-changes"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[1].source").value("MAIL"))
			.andExpect(jsonPath("$[1].mailEventId").value(9))
			.andExpect(jsonPath("$[1].mailSubject").value("면접 일정 안내"))
			.andExpect(jsonPath("$[1].revertedAt").exists())
			.andExpect(jsonPath("$[0].createdAt").exists());
	}

	@Test
	void 되돌리기_본문_없이() throws Exception { // BR-PRG-09 docs/규칙.md:55
		given(service.revert(eq(ME), eq(3L), isNull())).willReturn(new RevertResult(APP, false));

		mvc.perform(post("/api/stage-changes/3/revert"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.application.id").value(7))
			.andExpect(jsonPath("$.deleteSuggested").value(false));
	}

	@Test
	void 되돌리기_선택지() throws Exception { // BR-PRG-09 docs/규칙.md:51-53
		given(service.revert(ME, 3, RevertChoice.MARK_MAIL_ONLY)).willReturn(new RevertResult(APP, true));

		mvc.perform(post("/api/stage-changes/3/revert").contentType(MediaType.APPLICATION_JSON)
			.content("{\"choice\":\"MARK_MAIL_ONLY\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.deleteSuggested").value(true));
	}

	@Test
	void 오류_코드() throws Exception {
		given(service.stageChanges(ME, 1)).willThrow(new NoSuchElementException("없음"));
		given(service.revert(eq(ME), eq(2L), any())).willThrow(new IllegalArgumentException("선택지"));
		given(service.revert(eq(ME), eq(3L), any())).willThrow(new IllegalStateException("수동"));

		mvc.perform(get("/api/applications/1/stage-changes")).andExpect(status().isNotFound());
		mvc.perform(post("/api/stage-changes/2/revert")).andExpect(status().isBadRequest());
		mvc.perform(post("/api/stage-changes/3/revert")).andExpect(status().isConflict());
	}

}
