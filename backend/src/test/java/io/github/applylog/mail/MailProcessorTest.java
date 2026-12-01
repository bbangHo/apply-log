package io.github.applylog.mail;

import static io.github.applylog.progress.Stage.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmException;
import io.github.applylog.llm.LlmReply;
import io.github.applylog.llm.LlmService;
import io.github.applylog.progress.Application;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.ChangeSource;
import io.github.applylog.progress.NewApplication;
import io.github.applylog.progress.Outcome;
import io.github.applylog.progress.ProgressChange;
import io.github.applylog.progress.RevertResult;
import io.github.applylog.progress.Stage;
import io.github.applylog.progress.StageChange;
import io.github.applylog.progress.TestDb;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

// 메일은 모두 지어낸 것이다. 근거: docs/규칙.md (줄 번호는 각 테스트에)
class MailProcessorTest {

	static final int BODY_CHARS = 200;

	ApplicationService service;

	LlmClient llm;

	MailProcessor processor;

	FakeMailSource inbox;

	long user;

	@BeforeAll
	static void docker() {
		assumeTrue(TestDb.dockerAvailable(), "Docker가 없어 DB 테스트를 건너뛴다");
	}

	@BeforeEach
	void setUp() {
		service = new ApplicationService(TestDb.jdbc());
		llm = mock(LlmClient.class);
		given(llm.model()).willReturn("fake-model");
		given(llm.chatJson(anyString(), anyString())).willThrow(new LlmException("가짜: 연결 안 됨", null));
		processor = new MailProcessor(TestDb.jdbc(), service, new LlmMailClassifier(new LlmService(llm, TestDb.jdbc())),
				BODY_CHARS);
		inbox = new FakeMailSource();
		user = TestDb.newUser();
	}

	Application register(String company, Stage stage) {
		return service.register(user, new NewApplication(company, null, null, null, stage));
	}

	Mail receive(String fromName, String subject, String body) {
		Mail mail = inbox.put(fromName, subject, body);
		processor.process(user, mail);
		return mail;
	}

	Application current(Application app) {
		return service.list(user).stream().filter(a -> a.id() == app.id()).findFirst().orElseThrow();
	}

	Map<String, Object> event(Mail mail) {
		return TestDb.jdbc().sql("SELECT status, application_id, category, confidence, classified_by FROM mail_events WHERE user_id = ? AND message_id = ?")
			.params(user, mail.messageId())
			.query()
			.singleRow();
	}

	// BR-MAIL-02 (docs/규칙.md:65), BR-PRG-08 (docs/규칙.md:50): 키워드 규칙으로 분류한 메일은 확신도 1.0으로 자동 반영하고, 출처 메일 이력을 남긴다.
	@Test
	void BR_MAIL_02_규칙으로_분류하면_확신도_1_0으로_반영하고_이력_출처는_메일() {
		Application app = register("가짜상사", APPLIED);

		Mail mail = receive("", "[가짜상사] 서류 전형 합격 안내", "축하드립니다.");

		assertThat(current(app).stage()).isEqualTo(DOCUMENT_PASSED);
		Map<String, Object> e = event(mail);
		assertThat(e).containsEntry("status", "APPLIED").containsEntry("application_id", app.id())
			.containsEntry("category", "DOCUMENT_PASSED").containsEntry("classified_by", "RULE");
		assertThat((BigDecimal) e.get("confidence")).isEqualByComparingTo("1.0");
		List<StageChange> history = service.stageChanges(user, app.id());
		StageChange last = history.get(history.size() - 1);
		assertThat(last.source()).isEqualTo(ChangeSource.MAIL);
		assertThat(last.stage()).isEqualTo(DOCUMENT_PASSED);
	}

	// BR-PRG-07 (docs/규칙.md:49): 메일에 적힌 면접 차수로 반영한다.
	@Test
	void BR_PRG_07_메일의_면접_차수로_반영() {
		Application app = register("가짜상사", DOCUMENT_PASSED);

		receive("", "[가짜상사] 2차 면접 안내", "일시를 확인해 주세요.");

		assertThat(current(app).stage()).isEqualTo(INTERVIEW);
		assertThat(current(app).round()).isEqualTo(2);
	}

	// BR-MAIL-07 (docs/규칙.md:70): 제목, 본문 앞부분, 발신자 표시 이름 어디에 회사 이름이 있어도 매칭한다.
	@Test
	void BR_MAIL_07_제목_본문_앞부분_발신자_이름으로_매칭() {
		Application bySubject = register("제목상사", APPLIED);
		Application byBody = register("본문상사", APPLIED);
		Application bySender = register("발신상사", APPLIED);

		receive("", "[제목상사] 서류 전형 합격", "");
		receive("", "결과 안내", "본문상사 채용 담당자입니다. 서류 전형에 합격하셨습니다.");
		receive("발신상사 채용팀", "결과 안내", "서류 전형 합격을 축하드립니다.");

		assertThat(List.of(current(bySubject), current(byBody), current(bySender)))
			.extracting(Application::stage).containsOnly(DOCUMENT_PASSED);
	}

	// BR-MAIL-07: 본문 앞부분 밖에만 회사 이름이 있으면 매칭하지 않는다.
	@Test
	void BR_MAIL_07_본문_앞부분_밖의_회사_이름은_보지_않는다() {
		Application app = register("뒤쪽상사", APPLIED);

		Mail mail = receive("", "결과 안내", "서류 전형 합격을 축하드립니다." + " ".repeat(BODY_CHARS) + "뒤쪽상사 드림");

		assertThat(current(app).stage()).isEqualTo(APPLIED);
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW");
	}

	// BR-MAIL-07: 비교할 때 양쪽에서 공백, "(주)", "주식회사"를 뺀다.
	@Test
	void BR_MAIL_07_공백과_주식회사_표기는_빼고_비교() {
		Application app = register("(주) 가짜 상사", APPLIED);

		receive("", "[주식회사 가짜상사] 서류 전형 합격", "");

		assertThat(current(app).stage()).isEqualTo(DOCUMENT_PASSED);
	}

	// BR-MAIL-07: 두 건 이상 걸리면 확인함으로 보낸다. BR-APP-02 (docs/규칙.md:11): 같은 회사에 진행 중인 지원이 여러 건일 수 있다.
	@Test
	void BR_MAIL_07_두_건_이상_걸리면_확인함() {
		Application first = register("가짜상사", APPLIED);
		Application second = register("가짜상사", APPLIED);

		Mail mail = receive("", "[가짜상사] 서류 전형 합격", "");

		assertThat(List.of(current(first), current(second))).extracting(Application::stage).containsOnly(APPLIED);
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW").containsEntry("application_id", null);
	}

	// BR-MAIL-07: 진행 중인 지원만 매칭한다.
	@Test
	void BR_MAIL_07_종료된_지원은_매칭하지_않는다() {
		Application closed = register("가짜상사", APPLIED);
		service.changeProgress(user, closed.id(), new ProgressChange(APPLIED, 1, Outcome.WITHDRAWN));
		Application open = register("가짜상사", APPLIED);

		receive("", "[가짜상사] 서류 전형 합격", "");

		assertThat(current(open).stage()).isEqualTo(DOCUMENT_PASSED);
		assertThat(current(closed).stage()).isEqualTo(APPLIED);
	}

	// BR-MAIL-05 (docs/규칙.md:68): 매칭되는 지원이 없는 지원접수 메일은 지원완료 단계로 지원과 회사를 만든다. 첫 이력 출처는 메일.
	@Test
	void BR_MAIL_05_지원접수_메일이면_회사와_지원을_새로_만든다() {
		Mail mail = receive("", "[새상사] 지원서 접수 완료 안내", "지원해 주셔서 감사합니다.");

		Application created = service.list(user).get(0);
		assertThat(created.companyName()).isEqualTo("새상사");
		assertThat(created.stage()).isEqualTo(APPLIED);
		assertThat(created.outcome()).isEqualTo(Outcome.IN_PROGRESS);
		assertThat(event(mail)).containsEntry("status", "APPLIED").containsEntry("application_id", created.id());
		List<StageChange> history = service.stageChanges(user, created.id());
		assertThat(history).hasSize(1);
		assertThat(history.get(0).source()).isEqualTo(ChangeSource.MAIL);
		assertThat(history.get(0).mailEventId()).isNotNull();
	}

	// BR-MAIL-05: 회사가 이미 있으면 그 회사에 지원만 만든다.
	@Test
	void BR_MAIL_05_있는_회사면_회사는_새로_만들지_않는다() {
		service.delete(user, register("기존상사", APPLIED).id()); // 지원은 지워도 회사는 남는다

		receive("", "[기존상사] 지원서 접수 완료", "");

		assertThat(service.list(user)).extracting(Application::companyName).containsExactly("기존상사");
		assertThat(TestDb.jdbc().sql("SELECT count(*) FROM companies WHERE user_id = ?").param(user)
			.query(Integer.class).single()).isEqualTo(1);
	}

	// BR-MAIL-05: 제목에 [회사]가 없으면 발신자 표시 이름에서 뒤쪽 부서 표기를 빼고 회사 이름으로 쓴다.
	@Test
	void BR_MAIL_05_발신자_이름으로_회사를_만든다() {
		receive("발신상사 채용팀", "지원서 접수 완료 안내", "");

		assertThat(service.list(user)).extracting(Application::companyName).containsExactly("발신상사");
	}

	// BR-MAIL-05: 회사 이름을 찾지 못하면 만들지 않고 확인함으로 보낸다.
	@Test
	void BR_MAIL_05_회사_이름을_못_찾으면_확인함() {
		Mail mail = receive("채용팀", "지원서 접수 완료 안내", "");

		assertThat(service.list(user)).isEmpty();
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW").containsEntry("application_id", null);
	}

	// BR-PRG-03 (docs/규칙.md:45)와 BR-MAIL-07이 어긋나는 곳 (2026-12-01 확정): 종료된 지원까지 회사 이름이 걸리면 새로 만들지 않고 확인함.
	@Test
	void BR_PRG_03_종료된_지원의_회사_지원접수_메일은_새로_만들지_않고_확인함() {
		Application closed = register("가짜상사", APPLIED);
		service.changeProgress(user, closed.id(), new ProgressChange(APPLIED, 1, Outcome.WITHDRAWN));

		Mail mail = receive("", "[가짜상사] 지원서 접수 완료", "");

		assertThat(service.list(user)).hasSize(1);
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW").containsEntry("application_id", null);
	}

	// BR-PRG-09 (docs/규칙.md:51): 메일로 만든 지원의 첫 이력은 되돌릴 수 없다. 메일만 틀린 분류로 표시하고 지원 삭제를 안내한다.
	@Test
	void BR_PRG_09_메일로_만든_지원의_첫_이력을_되돌리면_삭제_안내() {
		Mail mail = receive("", "[새상사] 지원서 접수 완료", "");
		Application created = service.list(user).get(0);
		StageChange first = service.stageChanges(user, created.id()).get(0);

		RevertResult result = service.revert(user, first.id(), null);

		assertThat(result.deleteSuggested()).isTrue();
		assertThat(result.application().stage()).isEqualTo(APPLIED);
		assertThat(TestDb.jdbc().sql("SELECT misclassified FROM mail_events WHERE user_id = ? AND message_id = ?")
			.params(user, mail.messageId()).query(Boolean.class).single()).isTrue();
	}

	@Test
	void 새_지원의_회사_이름_고르기() {
		assertThat(MailProcessor.companyName(mail("", "[ 가짜상사 ] 지원서 접수 완료"))).hasValue("가짜상사");
		assertThat(MailProcessor.companyName(mail("가짜상사 채용 담당자", "접수 안내"))).hasValue("가짜상사");
		assertThat(MailProcessor.companyName(mail("Fake Inc. Recruiting Team", "접수 안내"))).hasValue("Fake Inc.");
		assertThat(MailProcessor.companyName(mail("가짜상사", "접수 안내"))).hasValue("가짜상사");
		assertThat(MailProcessor.companyName(mail("", "접수 안내"))).isEmpty();
		assertThat(MailProcessor.companyName(mail("", "[(주)] 접수 안내"))).isEmpty();
	}

	static Mail mail(String fromName, String subject) {
		return new Mail("<id@test>", "", fromName, subject, "", java.time.OffsetDateTime.now());
	}

	// BR-MAIL-05 (docs/규칙.md:68): 매칭되는 지원이 없는 지원접수 외 메일은 확인함으로 보낸다.
	@Test
	void BR_MAIL_05_매칭되는_지원이_없으면_확인함() {
		register("가짜상사", APPLIED);

		Mail mail = receive("", "[다른상사] 서류 전형 합격", "");

		assertThat(event(mail)).containsEntry("status", "IN_REVIEW").containsEntry("application_id", null);
	}

	// BR-MAIL-04 (docs/규칙.md:67): 무관 메일은 반영하지 않고 무시한다. 회사 이름이 있어도 매칭보다 먼저다.
	@Test
	void BR_MAIL_04_무관_메일은_무시() {
		Application app = register("가짜상사", APPLIED);

		Mail mail = receive("", "(광고) 가짜상사 이번 주 채용 소식", "");

		assertThat(current(app).stage()).isEqualTo(APPLIED);
		assertThat(event(mail)).containsEntry("status", "IGNORED").containsEntry("category", "IRRELEVANT");
	}

	void llmAnswers(String json) {
		willReturn(new LlmReply(json, 120, 15)).given(llm).chatJson(anyString(), anyString());
	}

	Map<String, Object> llmCall(Mail mail) {
		return TestDb.jdbc().sql("""
				SELECT c.purpose, c.model, c.succeeded, c.input_tokens FROM llm_calls c
				JOIN mail_events m ON m.id = c.mail_event_id WHERE m.user_id = ? AND m.message_id = ?""")
			.params(user, mail.messageId())
			.query()
			.singleRow();
	}

	// BR-MAIL-03 (docs/규칙.md:66): 확신도 0.80은 반영한다. BR-LLM-01 (docs/규칙.md:25): 용도·모델·토큰·성공 여부와 대상 메일을 기록한다.
	@Test
	void BR_MAIL_03_LLM_확신도_0_80이면_반영하고_호출을_기록() {
		Application app = register("가짜상사", APPLIED);
		llmAnswers("{\"category\":\"DOCUMENT_PASSED\",\"confidence\":0.80}");

		Mail mail = receive("", "[가짜상사] 전형 결과 안내", "다음 전형에 함께하게 되었습니다.");

		assertThat(current(app).stage()).isEqualTo(DOCUMENT_PASSED);
		Map<String, Object> e = event(mail);
		assertThat(e).containsEntry("status", "APPLIED").containsEntry("category", "DOCUMENT_PASSED")
			.containsEntry("classified_by", "LLM");
		assertThat((BigDecimal) e.get("confidence")).isEqualByComparingTo("0.80");
		assertThat(llmCall(mail)).containsEntry("purpose", "MAIL_CLASSIFY").containsEntry("model", "fake-model")
			.containsEntry("succeeded", true).containsEntry("input_tokens", 120);
	}

	// BR-MAIL-03: 0.80 미만(0.79)은 확인함. 분류와 확신도는 기록한다.
	@Test
	void BR_MAIL_03_LLM_확신도_0_79면_확인함() {
		Application app = register("가짜상사", APPLIED);
		llmAnswers("{\"category\":\"DOCUMENT_PASSED\",\"confidence\":0.79}");

		Mail mail = receive("", "[가짜상사] 전형 결과 안내", "다음 전형에 함께하게 되었습니다.");

		assertThat(current(app).stage()).isEqualTo(APPLIED);
		Map<String, Object> e = event(mail);
		assertThat(e).containsEntry("status", "IN_REVIEW").containsEntry("category", "DOCUMENT_PASSED")
			.containsEntry("classified_by", "LLM").containsEntry("application_id", null);
		assertThat((BigDecimal) e.get("confidence")).isEqualByComparingTo("0.79");
	}

	// BR-MAIL-03: 소수 둘째 자리 아래는 버려 0.799도 0.80 미만으로 본다(저장 칸 NUMERIC(3,2)과 판정을 맞춤).
	@Test
	void BR_MAIL_03_LLM_확신도_0_799는_확인함() {
		Application app = register("가짜상사", APPLIED);
		llmAnswers("{\"category\":\"DOCUMENT_PASSED\",\"confidence\":0.799}");

		Mail mail = receive("", "[가짜상사] 전형 결과 안내", "");

		assertThat(current(app).stage()).isEqualTo(APPLIED);
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW");
	}

	// BR-MAIL-02, BR-LLM-01: LLM 호출이 실패하면 분류 없이 확인함. 실패도 대상 메일과 함께 기록한다.
	@Test
	void BR_MAIL_02_LLM_실패면_확인함() {
		Application app = register("가짜상사", APPLIED);

		Mail mail = receive("", "[가짜상사] 안내드립니다", "일정을 확인해 주세요.");

		assertThat(current(app).stage()).isEqualTo(APPLIED);
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW").containsEntry("category", null)
			.containsEntry("classified_by", null);
		assertThat(llmCall(mail)).containsEntry("purpose", "MAIL_CLASSIFY").containsEntry("succeeded", false);
	}

	// BR-MAIL-02: JSON이 아니거나, 모르는 분류값이거나, 확신도가 없거나 0~1 밖이면 확인함.
	@Test
	void BR_MAIL_02_LLM_답이_이상하면_확인함() {
		Application app = register("가짜상사", APPLIED);
		List<String> answers = List.of("서류 합격입니다", "{\"category\":", "{\"category\":\"PASSED\",\"confidence\":0.95}",
				"{\"category\":\"DOCUMENT_PASSED\"}", "{\"category\":\"DOCUMENT_PASSED\",\"confidence\":\"0.9\"}",
				"{\"category\":\"DOCUMENT_PASSED\",\"confidence\":1.5}");

		for (String answer : answers) {
			llmAnswers(answer);
			Mail mail = receive("", "[가짜상사] 전형 결과 안내", "");
			assertThat(event(mail)).as(answer).containsEntry("status", "IN_REVIEW").containsEntry("category", null);
		}
		assertThat(current(app).stage()).isEqualTo(APPLIED);
	}

	// BR-MAIL-02: 코드 블록으로 감싼 답도 읽는다(#7과 같음).
	@Test
	void BR_MAIL_02_코드_블록으로_감싼_답도_읽는다() {
		Application app = register("가짜상사", APPLIED);
		llmAnswers("```json\n{\"category\":\"REJECTED\",\"confidence\":0.93}\n```");

		receive("", "[가짜상사] 전형 결과 안내", "");

		assertThat(current(app).outcome()).isEqualTo(Outcome.FAILED);
	}

	// BR-MAIL-02: 키워드 규칙으로 정한 메일은 LLM을 부르지 않는다.
	@Test
	void BR_MAIL_02_규칙으로_정하면_LLM을_부르지_않는다() {
		register("가짜상사", APPLIED);

		receive("", "[가짜상사] 서류 전형 합격", "");

		then(llm).should(never()).chatJson(anyString(), anyString());
	}

	// LLM에는 메일 앞 MAX_CHARS자만 보낸다(#7의 MAX_CHARS 방식).
	@Test
	void LLM에는_메일_앞부분만_보낸다() {
		llmAnswers("{\"category\":\"IRRELEVANT\",\"confidence\":0.9}");

		receive("", "안내", "가".repeat(LlmMailClassifier.MAX_CHARS * 2));

		ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
		then(llm).should().chatJson(anyString(), sent.capture());
		assertThat(sent.getValue()).hasSize(LlmMailClassifier.MAX_CHARS).startsWith("제목: 안내");
	}

	// BR-MAIL-05와 함께: LLM이 확신한 지원접수 메일도 매칭이 없으면 지원을 새로 만든다.
	@Test
	void BR_MAIL_05_LLM이_지원접수로_분류해도_새로_만든다() {
		llmAnswers("{\"category\":\"RECEIVED\",\"confidence\":0.9}");

		receive("", "[엘엘상사] 지원해 주셔서 감사합니다", "");

		assertThat(service.list(user)).extracting(Application::companyName, Application::stage)
			.containsExactly(org.assertj.core.groups.Tuple.tuple("엘엘상사", APPLIED));
	}

	// BR-PRG-05 (docs/규칙.md:47): 판정 함수가 확인함으로 보낸 메일도 매칭한 지원을 기록한다.
	@Test
	void 판정이_확인함이면_지원만_연결하고_바꾸지_않는다() {
		Application app = register("가짜상사", INTERVIEW);

		Mail mail = receive("", "[가짜상사] 서류 전형 합격", "");

		assertThat(current(app).stage()).isEqualTo(INTERVIEW);
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW").containsEntry("application_id", app.id());
	}

	// BR-MAIL-06 (docs/규칙.md:69): 이미 처리한 Message-ID의 메일은 다시 처리하지 않는다.
	@Test
	void BR_MAIL_06_같은_Message_ID는_다시_처리하지_않는다() {
		Application app = register("가짜상사", APPLIED);
		Mail mail = receive("", "[가짜상사] 서류 전형 합격", "");
		service.changeProgress(user, app.id(), new ProgressChange(APPLIED, 1, null)); // 사용자가 직접 되돌려 둠

		processor.process(user, mail);

		assertThat(current(app).stage()).isEqualTo(APPLIED);
		assertThat(TestDb.jdbc().sql("SELECT count(*) FROM mail_events WHERE user_id = ?").param(user)
			.query(Integer.class).single()).isEqualTo(1);
	}

	// BR-USR-01 (docs/규칙.md:20): 다른 사용자의 지원에는 매칭하지 않는다.
	@Test
	void BR_USR_01_다른_사용자의_지원은_매칭하지_않는다() {
		long other = TestDb.newUser();
		service.register(other, new NewApplication("가짜상사", null, null, null, APPLIED));

		Mail mail = receive("", "[가짜상사] 서류 전형 합격", "");

		assertThat(service.list(other)).extracting(Application::stage).containsExactly(APPLIED);
		assertThat(event(mail)).containsEntry("status", "IN_REVIEW");
	}

}
