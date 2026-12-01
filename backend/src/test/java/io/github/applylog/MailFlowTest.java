package io.github.applylog;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.applylog.mail.FakeMailSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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

	// BR-MAIL-04 (docs/규칙.md:67)
	@Test
	void 무관_메일은_단계를_바꾸지_않는다() throws Exception {
		long id = register("광고상사");
		inbox.put("", "(광고) 광고상사 이번 주 채용 소식", "뉴스레터입니다.");

		sync();

		mvc.perform(get("/api/applications/" + id + "/stage-changes")).andExpect(jsonPath("$.length()").value(1));
	}

}
