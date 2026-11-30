package io.github.applylog.progress;

import java.util.Objects;

/** 지원의 단계·차수·결과 */
public record Progress(Stage stage, int round, Outcome outcome) {

	public Progress {
		Objects.requireNonNull(stage, "stage");
		Objects.requireNonNull(outcome, "outcome");
		if (round < 1) {
			throw new IllegalArgumentException("차수는 1 이상이어야 한다: " + round);
		}
	}

}
