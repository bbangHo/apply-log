package io.github.applylog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.jayway.jsonpath.JsonPath;
import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmException;
import io.github.applylog.llm.LlmReply;
import io.github.applylog.mail.FakeMailSource;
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

// 이음매: 가짜 메일함에 메일을 넣고 확인함 API로 반영·넘기기한 뒤 지원 단계와 이력을 본다. 메일은 지어낸 것이다.
@Testcontainers(disabledWithoutDocker = true)
@Import({ TestcontainersConfiguration.class, InboxApiTest.Inbox.class })
@SpringBootTest
@AutoConfigureMockMvc
class InboxApiTest {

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

	@BeforeEach
	void llmFails() {
		given(llm.model()).willReturn("fake-model");
		given(llm.chatJson(anyString(), anyString())).willThrow(new LlmException("가짜: 연결 안 됨", null));
	}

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

	/** 확인함에서 제목으로 메일 id를 찾는다. */
	long inboxId(String subject) throws Exception {
		String list = mvc.perform(get("/api/inbox")).andExpect(status().isOk()).andReturn().getResponse()
			.getContentAsString();
		List<Object> ids = JsonPath.read(list, "$[?(@.subject == '" + subject + "')].id");
		return ((Number) ids.get(0)).longValue();
	}

	String resolve(long applicationId, String category) {
		return "{\"applicationId\":" + applicationId + ",\"category\":\"" + category + "\"}";
	}

	// BR-MAIL-07 (docs/규칙.md:70), BR-PRG-08 (docs/규칙.md:50)
	@Test
	void 두_건_매칭된_메일을_골라_반영하면_이력_출처는_메일() throws Exception {
		long first = register("확인상사");
		long second = register("확인상사");
		String subject = "확인상사 서류 전형 결과 안내";
		inbox.put("확인상사 채용팀", subject, "서류 전형에 합격하셨음을 알려드립니다.");
		sync();
		long mailId = inboxId(subject);

		mvc.perform(get("/api/inbox"))
			.andExpect(jsonPath("$[?(@.id == " + mailId + ")].category").value("DOCUMENT_PASSED"))
			.andExpect(jsonPath("$[?(@.id == " + mailId + ")].confidence").value(1.0))
			.andExpect(jsonPath("$[?(@.id == " + mailId + ")].candidates[*].id",
					containsInAnyOrder((int) first, (int) second)));

		mvc.perform(post("/api/inbox/" + mailId + "/resolve").contentType(MediaType.APPLICATION_JSON)
			.content(resolve(first, "DOCUMENT_PASSED")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.stage").value("DOCUMENT_PASSED"));

		mvc.perform(get("/api/applications/" + first + "/stage-changes"))
			.andExpect(jsonPath("$.length()").value(2))
			.andExpect(jsonPath("$[1].source").value("MAIL"))
			.andExpect(jsonPath("$[1].mailEventId").value((int) mailId));
		mvc.perform(get("/api/applications/" + second + "/stage-changes")).andExpect(jsonPath("$.length()").value(1));
		mvc.perform(get("/api/inbox")).andExpect(jsonPath("$[?(@.id == " + mailId + ")]", empty()));
		String saved = db.sql("SELECT status || ' ' || classified_by FROM mail_events WHERE id = ?")
			.param(mailId).query(String.class).single();
		assertThat(saved).isEqualTo("RESOLVED USER");

		// 이미 처리한 메일
		mvc.perform(post("/api/inbox/" + mailId + "/resolve").contentType(MediaType.APPLICATION_JSON)
			.content(resolve(first, "DOCUMENT_PASSED"))).andExpect(status().isConflict());
		mvc.perform(post("/api/inbox/" + mailId + "/skip")).andExpect(status().isConflict());
	}

	// BR-MAIL-03 (docs/규칙.md:66)
	@Test
	void 확신도_낮은_메일을_넘기면_반영하지_않는다() throws Exception {
		long id = register("넘김상사");
		willReturn(new LlmReply("{\"category\":\"DOCUMENT_PASSED\",\"confidence\":0.50}", 1, 1)).given(llm)
			.chatJson(anyString(), anyString()); // 던지게 해 둔 스텁이라 given(llm.chatJson(..))으로는 못 바꾼다
		String subject = "[넘김상사] 전형 안내";
		inbox.put("", subject, "다음 전형에 함께하게 되었습니다.");
		sync();
		long mailId = inboxId(subject);

		mvc.perform(get("/api/inbox"))
			.andExpect(jsonPath("$[?(@.id == " + mailId + ")].confidence").value(0.5))
			.andExpect(jsonPath("$[?(@.id == " + mailId + ")].candidates[*].id").value((int) id));

		mvc.perform(post("/api/inbox/" + mailId + "/skip")).andExpect(status().isNoContent());

		mvc.perform(get("/api/inbox")).andExpect(jsonPath("$[?(@.id == " + mailId + ")]", empty()));
		mvc.perform(get("/api/applications/" + id + "/stage-changes")).andExpect(jsonPath("$.length()").value(1));
	}

	// BR-USR-01 (docs/규칙.md:20)
	@Test
	void 없는_메일_남의_메일_잘못된_요청() throws Exception {
		String subject = "후보없음 안내 메일";
		inbox.put("", subject, "아무 회사 이름도 없는 본문");
		sync();
		long mailId = inboxId(subject);
		long app = register("요청상사");
		mvc.perform(get("/api/inbox"))
			.andExpect(jsonPath("$[?(@.id == " + mailId + ")].category").value(contains(nullValue())))
			.andExpect(jsonPath("$[?(@.id == " + mailId + ")].candidates[*]", empty()));

		long other = db.sql("INSERT INTO users (email) VALUES ('other-inbox@test') RETURNING id").query(Long.class).single();
		long othersMail = db.sql("""
				INSERT INTO mail_events (user_id, message_id, from_address, subject, body_text, received_at, status)
				VALUES (?, '<other@test>', 'hr@example.com', '남의 메일', '본문', now(), 'IN_REVIEW') RETURNING id""")
			.param(other).query(Long.class).single();

		mvc.perform(post("/api/inbox/999999999/skip")).andExpect(status().isNotFound());
		mvc.perform(post("/api/inbox/" + othersMail + "/skip")).andExpect(status().isNotFound());
		mvc.perform(post("/api/inbox/" + othersMail + "/resolve").contentType(MediaType.APPLICATION_JSON)
			.content(resolve(app, "RECEIVED"))).andExpect(status().isNotFound());
		mvc.perform(post("/api/inbox/" + mailId + "/resolve").contentType(MediaType.APPLICATION_JSON)
			.content("{\"applicationId\":" + app + "}")).andExpect(status().isBadRequest());
		mvc.perform(post("/api/inbox/" + mailId + "/resolve").contentType(MediaType.APPLICATION_JSON)
			.content(resolve(app, "IRRELEVANT"))).andExpect(status().isBadRequest());
		mvc.perform(post("/api/inbox/" + mailId + "/resolve").contentType(MediaType.APPLICATION_JSON)
			.content(resolve(999999999, "RECEIVED"))).andExpect(status().isNotFound());
		mvc.perform(get("/api/inbox")).andExpect(jsonPath("$[?(@.id == " + mailId + ")].id").value((int) mailId));
	}

}
