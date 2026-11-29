package io.github.applylog.progress;

import java.time.OffsetDateTime;

/** 단계 이력. 단계·차수·결과는 바뀐 뒤 값이다. */
public record StageChange(long id, Stage stage, int round, Outcome outcome, ChangeSource source, Long mailEventId,
		OffsetDateTime revertedAt, OffsetDateTime createdAt) {

	public Progress progress() {
		return new Progress(stage, round, outcome);
	}

}
