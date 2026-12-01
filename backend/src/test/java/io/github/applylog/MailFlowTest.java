package io.github.applylog;

import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.jayway.jsonpath.JsonPath;
import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmReply;
import io.github.applylog.mail.FakeMailSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;

// 이음매: 가짜 메일함에 메일을 넣고 HTTP API 응답으로 지원 단계 변화를 본다 (#2 테스트 결정). 메일은 지어낸 것이다.
@Testcontainers(disabledWithoutDocker = true)
@Import({ TestcontainersConfiguration.class, MailFlowTest.Inbox.class })
@SpringBootTest
@AutoConfigureMockMvc
class MailFlowTest {

	@TestConfiguration(proxyBeanMethods = false)
	static class Inbox {

		@Bean
		FakeMailSource fakeMailSource() {
			return new FakeMailSource();
		}

	}

	@Autowired
	MockMvc mvc;

	@Autowired
	FakeMailSource inbox;

	@MockitoBean
	LlmClient llm;

	long register(String company) throws Exception {
		String body = mvc.perform(post("/api/applications").contentType(MediaType.APPLICATION_JSON)
			.content("{\"companyName\":\"" + company + "\",\"stage\":\"APPLIED\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		return ((Number) JsonPath.read(body, "$.id")).longValue();
	}

	void sync() throws Exception {
		mvc.perform(post("/api/mail/sync")).andExpect(status().isNoContent());
	}

	// BR-MAIL-02 (docs/규칙.md:65), BR-PRG-08 (docs/규칙.md:50), BR-MAIL-06 (docs/규칙.md:69)
	@Test
	void 메일을_받으면_단계가_바뀌고_이력_출처는_메일() throws Exception {
		long id = register("흐름상사");
		inbox.put("흐름상사 채용팀", "서류 전형 결과 안내", "서류 전형에 합격하셨음을 알려드립니다.");

		sync();
		sync(); // 같은 메일을 다시 읽어도 이력이 늘지 않는다

		mvc.perform(get("/api/applications"))
			.andExpect(jsonPath("$[?(@.id == " + id + ")].stage", contains("DOCUMENT_PASSED")));
		mvc.perform(get("/api/applications/" + id + "/stage-changes"))
			.andExpect(jsonPath("$.length()").value(2))
			.andExpect(jsonPath("$[1].source").value("MAIL"))
			.andExpect(jsonPath("$[1].mailEventId").isNumber());
	}

	// BR-MAIL-05 (docs/규칙.md:68), BR-PRG-09 (docs/규칙.md:51)
	@Test
	void 지원접수_메일로_지원이_생기고_되돌리면_삭제_안내() throws Exception {
		inbox.put("", "[흐름신규] 지원서 접수 완료 안내", "지원해 주셔서 감사합니다.");

		sync();

		String list = mvc.perform(get("/api/applications"))
			.andExpect(jsonPath("$[?(@.companyName == '흐름신규')].stage", contains("APPLIED")))
			.andReturn().getResponse().getContentAsString();
		long id = ((Number) JsonPath.<List<Object>>read(list, "$[?(@.companyName == '흐름신규')].id").get(0)).longValue();
		String changes = mvc.perform(get("/api/applications/" + id + "/stage-changes"))
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].source").value("MAIL"))
			.andReturn().getResponse().getContentAsString();
		long first = ((Number) JsonPath.read(changes, "$[0].id")).longValue();

		mvc.perform(post("/api/stage-changes/" + first + "/revert"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.deleteSuggested").value(true))
			.andExpect(jsonPath("$.application.stage").value("APPLIED"));
	}

	// BR-MAIL-03 (docs/규칙.md:66): 규칙으로 못 정한 메일을 LLM이 분류한다. 확신도 0.80은 반영, 0.79는 확인함.
	@Test
	void LLM_확신도_0_80은_반영_0_79는_그대로() throws Exception {
		long at80 = register("경계팔십");
		long at79 = register("경계칠십구");
		given(llm.model()).willReturn("fake-model");

		given(llm.chatJson(anyString(), anyString()))
			.willReturn(new LlmReply("{\"category\":\"DOCUMENT_PASSED\",\"confidence\":0.80}", 1, 1));
		inbox.put("", "[경계팔십] 전형 결과 안내", "다음 전형에 함께하게 되었습니다.");
		sync();
		given(llm.chatJson(anyString(), anyString()))
			.willReturn(new LlmReply("{\"category\":\"DOCUMENT_PASSED\",\"confidence\":0.79}", 1, 1));
		inbox.put("", "[경계칠십구] 전형 결과 안내", "다음 전형에 함께하게 되었습니다.");
		sync();

		mvc.perform(get("/api/applications"))
			.andExpect(jsonPath("$[?(@.id == " + at80 + ")].stage", contains("DOCUMENT_PASSED")))
			.andExpect(jsonPath("$[?(@.id == " + at79 + ")].stage", contains("APPLIED")));
	}

	// BR-MAIL-04 (docs/규칙.md:67)
	@Test
	void 무관_메일은_단계를_바꾸지_않는다() throws Exception {
		long id = register("광고상사");
		inbox.put("", "(광고) 광고상사 이번 주 채용 소식", "뉴스레터입니다.");

		sync();

		mvc.perform(get("/api/applications/" + id + "/stage-changes")).andExpect(jsonPath("$.length()").value(1));
	}

}
