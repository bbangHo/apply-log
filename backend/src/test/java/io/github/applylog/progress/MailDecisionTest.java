package io.github.applylog.progress;

import static io.github.applylog.progress.MailCategory.*;
import static io.github.applylog.progress.Outcome.*;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

// 근거: docs/규칙.md:29-49 (BR-PRG-01~07)
class MailDecisionTest {

	static Progress p(Stage stage, int round, Outcome outcome) {
		return new Progress(stage, round, outcome);
	}

	static Progress inProgress(Stage stage, int round) {
		return p(stage, round, IN_PROGRESS);
	}

	static MailDecision apply(Stage stage, int round, Outcome outcome) {
		return new MailDecision.Apply(p(stage, round, outcome));
	}

	static final MailDecision IGNORE = new MailDecision.Ignore();

	static final MailDecision REVIEW = new MailDecision.Review();

	@Nested
	class BR_PRG_02_분류별_반영값 { // BR-PRG-02 docs/규칙.md:30-43

		@Test
		void 지원접수는_지원완료로() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERESTED, 1), RECEIVED, null))
				.isEqualTo(apply(Stage.APPLIED, 1, IN_PROGRESS));
		}

		@Test
		void 서류합격은_서류통과로() {
			assertThat(MailDecision.decide(inProgress(Stage.APPLIED, 1), DOCUMENT_PASSED, null))
				.isEqualTo(apply(Stage.DOCUMENT_PASSED, 1, IN_PROGRESS));
		}

		@Test
		void 코딩테스트_안내는_코딩테스트로() {
			assertThat(MailDecision.decide(inProgress(Stage.DOCUMENT_PASSED, 1), CODING_TEST, null))
				.isEqualTo(apply(Stage.CODING_TEST, 1, IN_PROGRESS));
		}

		@Test
		void 면접_안내는_면접으로() {
			assertThat(MailDecision.decide(inProgress(Stage.CODING_TEST, 1), INTERVIEW, null))
				.isEqualTo(apply(Stage.INTERVIEW, 1, IN_PROGRESS));
		}

		@Test
		void 최종합격은_결과만_합격_단계는_그대로() {
			assertThat(MailDecision.decide(inProgress(Stage.CODING_TEST, 1), FINAL_PASSED, null))
				.isEqualTo(apply(Stage.CODING_TEST, 1, PASSED));
		}

		@Test
		void 불합격은_결과만_불합격_단계는_그대로() {
			assertThat(MailDecision.decide(inProgress(Stage.APPLIED, 1), REJECTED, null))
				.isEqualTo(apply(Stage.APPLIED, 1, FAILED));
		}

		@Test // BR-PRG-02 docs/규칙.md:39
		void 면접이_아닌_단계로_반영할_때_차수는_1() {
			assertThat(MailDecision.decide(inProgress(Stage.APPLIED, 3), DOCUMENT_PASSED, null))
				.isEqualTo(apply(Stage.DOCUMENT_PASSED, 1, IN_PROGRESS));
			assertThat(MailDecision.decide(inProgress(Stage.INTERESTED, 2), RECEIVED, 5))
				.isEqualTo(apply(Stage.APPLIED, 1, IN_PROGRESS));
		}

		// BR-MAIL-04와 같은 내용 (docs/규칙.md:43, :67)
		@ParameterizedTest
		@EnumSource(Stage.class)
		void 무관은_반영하지_않는다(Stage stage) {
			assertThat(MailDecision.decide(inProgress(stage, 1), IRRELEVANT, null)).isEqualTo(IGNORE);
		}

	}

	@Nested
	class BR_PRG_03_종료된_지원 { // BR-PRG-03 docs/규칙.md:45

		@ParameterizedTest
		@EnumSource(value = Outcome.class, names = { "PASSED", "FAILED", "WITHDRAWN" })
		void 앞으로_가는_메일도_확인함으로(Outcome closed) {
			assertThat(MailDecision.decide(p(Stage.APPLIED, 1, closed), INTERVIEW, null)).isEqualTo(REVIEW);
		}

		// BR-PRG-03이 BR-PRG-04보다 먼저: 뒤로 가는 지원접수도 무시가 아니라 확인함 (docs/규칙.md:45)
		@ParameterizedTest
		@EnumSource(value = Outcome.class, names = { "PASSED", "FAILED", "WITHDRAWN" })
		void 지원접수_메일도_확인함으로(Outcome closed) {
			assertThat(MailDecision.decide(p(Stage.DOCUMENT_PASSED, 1, closed), RECEIVED, null)).isEqualTo(REVIEW);
			assertThat(MailDecision.decide(p(Stage.INTERESTED, 1, closed), RECEIVED, null)).isEqualTo(REVIEW);
			assertThat(MailDecision.decide(p(Stage.APPLIED, 1, closed), RECEIVED, null)).isEqualTo(REVIEW);
		}

		// BR-MAIL-04가 BR-PRG-03보다 먼저 (docs/규칙.md:67)
		@ParameterizedTest
		@EnumSource(value = Outcome.class, names = { "PASSED", "FAILED", "WITHDRAWN" })
		void 무관_메일은_종료된_지원이어도_무시(Outcome closed) {
			assertThat(MailDecision.decide(p(Stage.INTERVIEW, 1, closed), IRRELEVANT, null)).isEqualTo(IGNORE);
		}

		@ParameterizedTest
		@EnumSource(value = Outcome.class, names = { "PASSED", "FAILED", "WITHDRAWN" })
		void 결과_메일도_확인함으로(Outcome closed) {
			assertThat(MailDecision.decide(p(Stage.INTERVIEW, 2, closed), FINAL_PASSED, null)).isEqualTo(REVIEW);
			assertThat(MailDecision.decide(p(Stage.INTERVIEW, 2, closed), REJECTED, null)).isEqualTo(REVIEW);
		}

	}

	@Nested
	class BR_PRG_04_뒤로_가는_지원접수 { // BR-PRG-04, BR-PRG-01 docs/규칙.md:46, :29

		@ParameterizedTest
		@EnumSource(value = Stage.class, names = { "DOCUMENT_PASSED", "CODING_TEST", "INTERVIEW" })
		void 무시한다(Stage current) {
			assertThat(MailDecision.decide(inProgress(current, 1), RECEIVED, null)).isEqualTo(IGNORE);
		}

	}

	@Nested
	class BR_PRG_05_뒤로_가는_그밖의_메일 { // BR-PRG-05, BR-PRG-01 docs/규칙.md:47, :29

		@Test
		void 서류합격이_코딩테스트보다_앞이면_확인함() {
			assertThat(MailDecision.decide(inProgress(Stage.CODING_TEST, 1), DOCUMENT_PASSED, null)).isEqualTo(REVIEW);
		}

		@Test
		void 면접_중에_코딩테스트_안내는_확인함() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 1), CODING_TEST, null)).isEqualTo(REVIEW);
		}

		@Test
		void 면접_중에_서류합격은_확인함() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 3), DOCUMENT_PASSED, null)).isEqualTo(REVIEW);
		}

	}

	@Nested
	class BR_PRG_06_같은_단계 { // BR-PRG-06 docs/규칙.md:48

		@Test
		void 지원완료에_지원접수는_무시() {
			assertThat(MailDecision.decide(inProgress(Stage.APPLIED, 1), RECEIVED, null)).isEqualTo(IGNORE);
		}

		@Test
		void 서류통과에_서류합격은_무시() {
			assertThat(MailDecision.decide(inProgress(Stage.DOCUMENT_PASSED, 1), DOCUMENT_PASSED, null)).isEqualTo(IGNORE);
		}

		@Test
		void 코딩테스트에_코딩테스트_안내는_무시() {
			assertThat(MailDecision.decide(inProgress(Stage.CODING_TEST, 1), CODING_TEST, null)).isEqualTo(IGNORE);
		}

	}

	@Nested
	class BR_PRG_07_면접_차수 { // BR-PRG-07, BR-PRG-01 docs/규칙.md:49, :29

		@Test
		void 차수_없고_면접_전이면_1차() {
			assertThat(MailDecision.decide(inProgress(Stage.APPLIED, 1), INTERVIEW, null))
				.isEqualTo(apply(Stage.INTERVIEW, 1, IN_PROGRESS));
		}

		@Test
		void 차수_없고_면접_중이면_현재_더하기_1() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 1), INTERVIEW, null))
				.isEqualTo(apply(Stage.INTERVIEW, 2, IN_PROGRESS));
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 2), INTERVIEW, null))
				.isEqualTo(apply(Stage.INTERVIEW, 3, IN_PROGRESS));
		}

		@Test
		void 차수가_있으면_그_값_면접_전() {
			assertThat(MailDecision.decide(inProgress(Stage.CODING_TEST, 1), INTERVIEW, 3))
				.isEqualTo(apply(Stage.INTERVIEW, 3, IN_PROGRESS));
		}

		@Test
		void 차수가_있으면_그_값_면접_중_바로_다음() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 2), INTERVIEW, 3))
				.isEqualTo(apply(Stage.INTERVIEW, 3, IN_PROGRESS));
		}

		@Test
		void 차수가_있으면_그_값_건너뛰어도() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 1), INTERVIEW, 4))
				.isEqualTo(apply(Stage.INTERVIEW, 4, IN_PROGRESS));
		}

		@Test
		void 같은_차수는_무시() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 2), INTERVIEW, 2)).isEqualTo(IGNORE);
		}

		@Test
		void 작은_차수는_확인함() {
			assertThat(MailDecision.decide(inProgress(Stage.INTERVIEW, 2), INTERVIEW, 1)).isEqualTo(REVIEW);
		}

	}

}
