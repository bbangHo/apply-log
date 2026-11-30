package io.github.applylog.progress;

import java.util.Objects;

/** 직접 변경 요청. outcome은 없을 수 있다 (BR-PRG-11). */
public record ProgressChange(Stage stage, int round, Outcome outcome) {

	public ProgressChange {
		Objects.requireNonNull(stage, "stage");
		if (round < 1) {
			throw new IllegalArgumentException("차수는 1 이상이어야 한다: " + round);
		}
	}

}
