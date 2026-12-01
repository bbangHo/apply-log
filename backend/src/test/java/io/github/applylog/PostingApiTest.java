package io.github.applylog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.jayway.jsonpath.JsonPath;

import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmException;
import io.github.applylog.llm.LlmReply;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

// 공고 붙여넣기 API를 HTTP로 요청하고 응답으로 검사한다. LLM은 정해진 답을 돌려주는 가짜다. 계약: docs/api/openapi.yaml
// 공고는 모두 지어낸 것이다.
@Testcontainers(disabledWithoutDocker = true)
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class PostingApiTest {

	static final String RAW = """
			[가나다소프트] 2027 상반기 백엔드 개발자 채용
			가나다소프트에서 Java/Spring 백엔드 개발자를 모십니다.
			접수 마감: 2027-01-15""";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@MockitoBean
	LlmClient llm;

	@BeforeEach
	void model() {
		given(llm.model()).willReturn("fake-model");
	}

	void llmAnswers(String json) {
		given(llm.chatJson(anyString(), anyString())).willReturn(new LlmReply(json, 321, 45));
	}

	Map<String, Object> lastLlmCall() {
		return jdbc.queryForMap("SELECT * FROM llm_calls ORDER BY id DESC LIMIT 1");
	}

	@Test
	void 미리보기는_뽑은_값을_돌려준다() throws Exception {
		llmAnswers("""
				{"companyName":"가나다소프트","postingTitle":"2027 상반기 백엔드 개발자","deadline":"2027-01-15"}""");

		parse(RAW).andExpect(status().isOk())
			.andExpect(jsonPath("$.companyName").value("가나다소프트"))
			.andExpect(jsonPath("$.postingTitle").value("2027 상반기 백엔드 개발자"))
			.andExpect(jsonPath("$.deadline").value("2027-01-15"))
			.andExpect(jsonPath("$.manualInput").value(false));
	}

	@Test
	void BR_LLM_01_호출마다_용도_모델_토큰_시간_성공을_기록한다() throws Exception { // BR-LLM-01 docs/규칙.md:25
		llmAnswers("{\"companyName\":\"가나다소프트\",\"postingTitle\":\"백엔드\",\"deadline\":null}");

		parse(RAW).andExpect(status().isOk());

		assertThat(lastLlmCall()).containsEntry("purpose", "POSTING_PARSE")
			.containsEntry("model", "fake-model")
			.containsEntry("input_tokens", 321)
			.containsEntry("output_tokens", 45)
			.containsEntry("succeeded", true)
			.containsEntry("mail_event_id", null)
			.containsKey("duration_ms");
	}

	@Test
	void BR_LLM_01_실패한_호출도_기록한다() throws Exception { // BR-LLM-01 docs/규칙.md:25
		given(llm.chatJson(anyString(), anyString())).willThrow(new LlmException("연결 실패", null));

		parse(RAW).andExpect(status().isOk()).andExpect(jsonPath("$.manualInput").value(true));

		assertThat(lastLlmCall()).containsEntry("succeeded", false).containsEntry("input_tokens", null);
	}

	@Test
	void LLM이_실패하면_직접_입력으로_안내한다() throws Exception {
		given(llm.chatJson(anyString(), anyString())).willThrow(new LlmException("시간 초과", null));

		parse(RAW).andExpect(status().isOk())
			.andExpect(jsonPath("$.manualInput").value(true))
			.andExpect(jsonPath("$.companyName").isEmpty())
			.andExpect(jsonPath("$.postingTitle").isEmpty());
	}

	@Test
	void JSON이_아닌_답이면_직접_입력으로_안내한다() throws Exception {
		llmAnswers("공고를 읽지 못했습니다");

		parse(RAW).andExpect(status().isOk()).andExpect(jsonPath("$.manualInput").value(true));
	}

	@Test
	void 회사나_제목을_못_뽑으면_뽑은_값은_채우고_직접_입력으로_안내한다() throws Exception {
		llmAnswers("{\"companyName\":\"가나다소프트\",\"postingTitle\":\"\",\"deadline\":\"마감 미정\"}");

		parse(RAW).andExpect(status().isOk())
			.andExpect(jsonPath("$.manualInput").value(true))
			.andExpect(jsonPath("$.companyName").value("가나다소프트"))
			.andExpect(jsonPath("$.postingTitle").isEmpty())
			.andExpect(jsonPath("$.deadline").isEmpty());
	}

	@Test
	void 코드_블록으로_감싼_답도_읽는다() throws Exception {
		llmAnswers("```json\n{\"companyName\":\"가나다소프트\",\"postingTitle\":\"백엔드\",\"deadline\":null}\n```");

		parse(RAW).andExpect(status().isOk()).andExpect(jsonPath("$.manualInput").value(false));
	}

	@Test
	void 빈_원문은_400() throws Exception {
		parse("  ").andExpect(status().isBadRequest());
	}

	@Test
	void BR_PST_01_저장하면_회사_공고_지원이_생기고_관심에서_시작한다() throws Exception { // BR-PST-01 docs/규칙.md:75
		String body = mvc.perform(post("/api/postings").contentType(MediaType.APPLICATION_JSON).content("""
				{"rawText":"가나다소프트 백엔드 채용 원문","companyName":"가나다소프트","postingTitle":"2027 상반기 백엔드 개발자",
				 "postingUrl":"https://example.com/jobs/1","deadline":"2027-01-15"}"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.companyName").value("가나다소프트"))
			.andExpect(jsonPath("$.postingTitle").value("2027 상반기 백엔드 개발자"))
			.andExpect(jsonPath("$.postingUrl").value("https://example.com/jobs/1"))
			.andExpect(jsonPath("$.deadline").value("2027-01-15"))
			.andExpect(jsonPath("$.stage").value("INTERESTED"))
			.andExpect(jsonPath("$.round").value(1))
			.andExpect(jsonPath("$.outcome").value("IN_PROGRESS"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		long id = ((Number) JsonPath.read(body, "$.id")).longValue();

		mvc.perform(get("/api/applications/" + id + "/stage-changes"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].stage").value("INTERESTED"))
			.andExpect(jsonPath("$[0].source").value("POSTING_PASTE"));
	}

	@Test
	void BR_PST_01_공고_제목이나_원문이_없으면_400() throws Exception { // BR-PST-01 docs/규칙.md:75
		save("{\"rawText\":\"원문\",\"companyName\":\"가나다소프트\"}").andExpect(status().isBadRequest());
		save("{\"rawText\":\" \",\"companyName\":\"가나다소프트\",\"postingTitle\":\"백엔드\"}").andExpect(status().isBadRequest());
		save("{\"rawText\":\"원문\",\"companyName\":\"\",\"postingTitle\":\"백엔드\"}").andExpect(status().isBadRequest());
	}

	ResultActions parse(String rawText) throws Exception {
		return mvc.perform(post("/api/postings/parse").contentType(MediaType.APPLICATION_JSON)
			.content("{\"rawText\":" + jsonString(rawText) + "}"));
	}

	ResultActions save(String json) throws Exception {
		return mvc.perform(post("/api/postings").contentType(MediaType.APPLICATION_JSON).content(json));
	}

	static String jsonString(String s) {
		return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
	}

}
