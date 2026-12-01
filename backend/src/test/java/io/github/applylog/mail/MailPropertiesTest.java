package io.github.applylog.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmReply;
import io.github.applylog.llm.LlmService;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.NewApplication;
import io.github.applylog.progress.Outcome;
import io.github.applylog.progress.ProgressChange;
import io.github.applylog.progress.Stage;
import io.github.applylog.progress.TestDb;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

// DB를 쓰는 속성 테스트라 시도 횟수를 줄인다. 메일은 모두 지어낸 것이다.
class MailPropertiesTest {

	static final List<String> COMPANIES = List.of("가짜상사", "모의전자");

	// 규칙에 걸리는 표현, 걸리지 않는 표현, 두 분류에 걸리는 표현을 섞는다.
	static final List<String> PHRASES = List.of("지원서 접수 완료", "서류 전형 합격", "코딩테스트 안내", "1차 면접 안내",
			"2차 면접 안내", "최종 합격하셨습니다", "함께하지 못하게 되었습니다", "(광고) 뉴스레터", "안내드립니다",
			"서류 전형 합격 및 1차 면접 안내");

	record Start(String company, Stage stage, int round, Outcome outcome) {
	}

	@Provide
	Arbitrary<Start> start() {
		return Combinators.combine(Arbitraries.of(COMPANIES), Arbitraries.of(Stage.class),
				Arbitraries.integers().between(1, 3), Arbitraries.of(Outcome.class)).as(Start::new);
	}

	@Provide
	Arbitrary<String[]> mail() {
		Arbitrary<String> company = Arbitraries.of(COMPANIES).injectNull(0.2);
		return Combinators.combine(company, Arbitraries.of(PHRASES), Arbitraries.of(true, false)).as((c, phrase, inSubject) -> {
			String who = c == null ? "" : "[" + c + "] ";
			return inSubject ? new String[] { "", who + phrase, "" } : new String[] { c == null ? "" : c, "결과 안내", phrase };
		});
	}

	// I3 (docs/규칙.md:112): 같은 메일(같은 Message-ID)을 두 번 처리해도 결과가 같다.
	// 메일함을 처음부터 다시 읽는 경우(BR-MAIL-08 docs/규칙.md:71)처럼 받은 메일 전부를 한 번 더 처리한다.
	@Property(tries = 30)
	void I3_같은_메일을_두_번_처리해도_결과가_같다(@ForAll @Size(min = 1, max = 3) List<@net.jqwik.api.From("start") Start> starts,
			@ForAll @Size(min = 1, max = 6) List<@net.jqwik.api.From("mail") String[]> parts) {
		Assume.that(TestDb.dockerAvailable());
		ApplicationService service = new ApplicationService(TestDb.jdbc());
		LlmClient llm = mock(LlmClient.class); // 규칙으로 못 정한 메일은 LLM이 확신해서 서류합격으로 답한다
		given(llm.model()).willReturn("fake-model");
		given(llm.chatJson(anyString(), anyString()))
			.willReturn(new LlmReply("{\"category\":\"DOCUMENT_PASSED\",\"confidence\":0.9}", 1, 1));
		MailProcessor processor = new MailProcessor(TestDb.jdbc(), service,
				new LlmMailClassifier(new LlmService(llm, TestDb.jdbc())), 200);
		long user = TestDb.newUser();
		for (Start s : starts) {
			long id = service.register(user, new NewApplication(s.company(), null, null, null, null)).id();
			service.changeProgress(user, id, new ProgressChange(s.stage(), s.round(), s.outcome()));
		}
		FakeMailSource inbox = new FakeMailSource();
		parts.forEach(p -> inbox.put(p[0], p[1], p[2]));

		inbox.fetch(user).forEach(m -> processor.process(user, m));
		List<Map<String, Object>> once = snapshot(user);
		inbox.fetch(user).forEach(m -> processor.process(user, m));

		assertThat(snapshot(user)).isEqualTo(once);
	}

	/** 지원(단계·차수·결과), 단계 이력, 메일 기록 전부 */
	private static List<Map<String, Object>> snapshot(long user) {
		return TestDb.jdbc().sql("""
				SELECT 'app' AS kind, a.id, a.stage, a.stage_round::text AS round, a.outcome, NULL AS extra
				FROM applications a WHERE a.user_id = :user
				UNION ALL
				SELECT 'change', s.id, s.stage, s.stage_round::text, s.outcome, s.mail_event_id::text
				FROM stage_changes s JOIN applications a ON a.id = s.application_id WHERE a.user_id = :user
				UNION ALL
				SELECT 'mail', m.id, m.status, m.category, m.classified_by, m.application_id::text
				FROM mail_events m WHERE m.user_id = :user
				ORDER BY 1, 2""")
			.param("user", user)
			.query()
			.listOfRows();
	}

}
