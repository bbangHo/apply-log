package io.github.applylog.progress;

/** 메일 하나를 지원에 어떻게 반영할지 정한 결과 (docs/규칙.md BR-PRG-02~07) */
public sealed interface MailDecision {

	/** 지원을 next로 바꾼다. */
	record Apply(Progress next) implements MailDecision {
	}

	/** 반영하지 않고 무시한다. */
	record Ignore() implements MailDecision {
	}

	/** 반영하지 않고 확인함으로 보낸다. */
	record Review() implements MailDecision {
	}

	/**
	 * DB 없이 판정만 한다.
	 * @param mailRound 메일에 적힌 차수. 없으면 null
	 */
	static MailDecision decide(Progress current, MailCategory category, Integer mailRound) {
		if (category == MailCategory.IRRELEVANT) {
			return new Ignore(); // BR-MAIL-04
		}
		if (current.outcome().closed()) {
			return new Review(); // BR-PRG-03
		}
		Progress next = next(current, category, mailRound);
		if (category == MailCategory.FINAL_PASSED || category == MailCategory.REJECTED) {
			return new Apply(next);
		}
		if (category == MailCategory.INTERVIEW && current.stage() == Stage.INTERVIEW) {
			// BR-PRG-07
			if (next.round() == current.round()) {
				return new Ignore();
			}
			return next.round() < current.round() ? new Review() : new Apply(next);
		}
		int order = next.stage().compareTo(current.stage());
		if (order == 0) {
			return new Ignore(); // BR-PRG-06
		}
		if (order < 0) {
			return category == MailCategory.RECEIVED ? new Ignore() : new Review(); // BR-PRG-04, 05
		}
		return new Apply(next);
	}

	/** 분류가 가리키는 반영값 (BR-PRG-02, 07). 반영할지는 따지지 않는다. 무관 메일은 반영값이 없다. */
	static Progress next(Progress current, MailCategory category, Integer mailRound) {
		// shortcut: 면접 아닌 단계로 갈 때 차수는 1로 둔다. 규칙에 없음(질문 목록), 정해지면 고친다.
		return switch (category) {
			case RECEIVED -> new Progress(Stage.APPLIED, 1, Outcome.IN_PROGRESS);
			case DOCUMENT_PASSED -> new Progress(Stage.DOCUMENT_PASSED, 1, Outcome.IN_PROGRESS);
			case CODING_TEST -> new Progress(Stage.CODING_TEST, 1, Outcome.IN_PROGRESS);
			case INTERVIEW -> new Progress(Stage.INTERVIEW, mailRound != null ? mailRound
					: current.stage() == Stage.INTERVIEW ? current.round() + 1 : 1, Outcome.IN_PROGRESS);
			case FINAL_PASSED -> new Progress(current.stage(), current.round(), Outcome.PASSED);
			case REJECTED -> new Progress(current.stage(), current.round(), Outcome.FAILED);
			case IRRELEVANT -> throw new IllegalArgumentException("무관 메일은 반영값이 없다");
		};
	}

}
