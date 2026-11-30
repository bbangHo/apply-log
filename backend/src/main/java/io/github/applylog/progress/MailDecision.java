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
		switch (category) {
			case FINAL_PASSED:
				return new Apply(new Progress(current.stage(), current.round(), Outcome.PASSED));
			case REJECTED:
				return new Apply(new Progress(current.stage(), current.round(), Outcome.FAILED));
			case INTERVIEW:
				return interview(current, mailRound);
			default:
				break;
		}
		Stage target = switch (category) {
			case RECEIVED -> Stage.APPLIED;
			case DOCUMENT_PASSED -> Stage.DOCUMENT_PASSED;
			default -> Stage.CODING_TEST;
		};
		int order = target.compareTo(current.stage());
		if (order == 0) {
			return new Ignore(); // BR-PRG-06
		}
		if (order < 0) {
			return category == MailCategory.RECEIVED ? new Ignore() : new Review(); // BR-PRG-04, 05
		}
		// shortcut: 면접 아닌 단계로 갈 때 차수는 1로 둔다. 규칙에 없음(질문 목록), 정해지면 고친다.
		return new Apply(new Progress(target, 1, Outcome.IN_PROGRESS));
	}

	// BR-PRG-07
	private static MailDecision interview(Progress current, Integer mailRound) {
		boolean inInterview = current.stage() == Stage.INTERVIEW;
		int round = mailRound != null ? mailRound : inInterview ? current.round() + 1 : 1;
		if (inInterview && round == current.round()) {
			return new Ignore();
		}
		if (inInterview && round < current.round()) {
			return new Review();
		}
		return new Apply(new Progress(Stage.INTERVIEW, round, Outcome.IN_PROGRESS));
	}

}
