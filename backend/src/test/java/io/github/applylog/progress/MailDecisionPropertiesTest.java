package io.github.applylog.progress;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class MailDecisionPropertiesTest {

	@Provide
	Arbitrary<Progress> anyProgress() {
		return Combinators.combine(Arbitraries.of(Stage.class), Arbitraries.integers().between(1, 10),
				Arbitraries.of(Outcome.class))
			.as(Progress::new);
	}

	@Provide
	Arbitrary<Integer> mailRound() {
		return Arbitraries.integers().between(1, 10).injectNull(0.3);
	}

	// I1 (docs/규칙.md:100): 메일 반영으로 단계가 앞 순서로 돌아가지 않는다. 면접 안에서는 차수도 순서다 (BR-PRG-01 docs/규칙.md:25).
	@Property
	void I1_메일_반영은_뒤로_가지_않는다(@ForAll("anyProgress") Progress current, @ForAll MailCategory category,
			@ForAll("mailRound") Integer mailRound) {
		if (MailDecision.decide(current, category, mailRound) instanceof MailDecision.Apply(Progress next)) {
			assertThat(next.stage()).isGreaterThanOrEqualTo(current.stage());
			if (next.stage() == Stage.INTERVIEW && current.stage() == Stage.INTERVIEW) {
				assertThat(next.round()).isGreaterThanOrEqualTo(current.round());
			}
		}
	}

	// I2 (docs/규칙.md:101): 종료된 지원은 메일 반영으로 바뀌지 않는다.
	@Property
	void I2_종료된_지원은_메일로_바뀌지_않는다(@ForAll("anyProgress") Progress current, @ForAll MailCategory category,
			@ForAll("mailRound") Integer mailRound) {
		if (current.outcome().closed()) {
			assertThat(MailDecision.decide(current, category, mailRound)).isNotInstanceOf(MailDecision.Apply.class);
		}
	}

}
