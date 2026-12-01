package io.github.applylog;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import io.github.applylog.llm.LlmClient;
import io.github.applylog.mail.FakeMailSource;
import io.github.applylog.web.CurrentUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;

// 이음매: HTTP API로 지원·메일을 만들고 GET /api/metrics 응답을 본다 (#15). 테스트마다 새 사용자라 다른 테스트 데이터가 섞이지 않는다.
// 메일은 지어낸 것이다.
@Testcontainers(disabledWithoutDocker = true)
@Import({ TestcontainersConfiguration.class, MetricsApiTest.Inbox.class })
@SpringBootTest
@AutoConfigureMockMvc
class MetricsApiTest {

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

	@Autowired
	JdbcClient db;

	@MockitoBean
	LlmClient llm;

	@MockitoBean
	CurrentUser currentUser;

	@BeforeEach
	void newUser() {
		long id = db.sql("INSERT INTO users (email) VALUES (?) RETURNING id")
			.param(UUID.randomUUID() + "@test")
			.query(Long.class)
			.single();
		given(currentUser.id()).willReturn(id);
	}

	long register(String company) throws Exception {
		String body = mvc.perform(post("/api/applications").contentType(MediaType.APPLICATION_JSON)
			.content("{\"companyName\":\"" + company + "\",\"stage\":\"APPLIED\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		return ((Number) JsonPath.read(body, "$.id")).longValue();
	}

	long lastChangeId(long applicationId) throws Exception {
		String body = mvc.perform(get("/api/applications/" + applicationId + "/stage-changes"))
			.andReturn().getResponse().getContentAsString();
		return ((Number) JsonPath.read(body, "$[-1].id")).longValue();
	}

	@Test
	void 이력도_메일도_없으면_분모_0이고_비율은_null() throws Exception {
		mvc.perform(get("/api/metrics"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.autoApplyRate.numerator").value(0))
			.andExpect(jsonPath("$.autoApplyRate.denominator").value(0))
			.andExpect(jsonPath("$.autoApplyRate.rate").value((Object) null))
			.andExpect(jsonPath("$.classificationAccuracy.numerator").value(0))
			.andExpect(jsonPath("$.classificationAccuracy.denominator").value(0))
			.andExpect(jsonPath("$.classificationAccuracy.rate").value((Object) null));
	}

	@Test
	void 직접_등록만_있으면_자동_반영률_0이고_정확도_분모는_0() throws Exception {
		register("지표직접");

		mvc.perform(get("/api/metrics"))
			.andExpect(jsonPath("$.autoApplyRate.numerator").value(0))
			.andExpect(jsonPath("$.autoApplyRate.denominator").value(1))
			.andExpect(jsonPath("$.autoApplyRate.rate").value(0.0))
			.andExpect(jsonPath("$.classificationAccuracy.denominator").value(0))
			.andExpect(jsonPath("$.classificationAccuracy.rate").value((Object) null));
	}

	// BR-PRG-09: 되돌린 메일은 틀린 분류로 표시되어 정확도 분자에서 빠진다. 되돌린 이력도 자동 반영으로 센다.
	@Test
	void 되돌린_메일은_정확도에서_빠지고_자동_반영률에는_남는다() throws Exception {
		register("지표유지");
		long wrong = register("지표되돌림");
		inbox.put("지표유지 채용팀", "서류 전형 결과 안내", "서류 전형에 합격하셨음을 알려드립니다.");
		inbox.put("지표되돌림 채용팀", "서류 전형 결과 안내", "서류 전형에 합격하셨음을 알려드립니다.");
		inbox.put("", "(광고) 이번 주 채용 소식", "뉴스레터입니다."); // 무관 메일은 어느 지표에도 들어가지 않는다
		mvc.perform(post("/api/mail/sync")).andExpect(status().isNoContent());

		mvc.perform(post("/api/stage-changes/" + lastChangeId(wrong) + "/revert")).andExpect(status().isOk());

		// 이력: 직접 2 + 메일 2(하나는 되돌림). 메일로 바꾼 메일 2통 중 1통을 되돌림
		mvc.perform(get("/api/metrics"))
			.andExpect(jsonPath("$.autoApplyRate.numerator").value(2))
			.andExpect(jsonPath("$.autoApplyRate.denominator").value(4))
			.andExpect(jsonPath("$.autoApplyRate.rate").value(0.5))
			.andExpect(jsonPath("$.classificationAccuracy.numerator").value(1))
			.andExpect(jsonPath("$.classificationAccuracy.denominator").value(2))
			.andExpect(jsonPath("$.classificationAccuracy.rate").value(0.5));
	}

}
