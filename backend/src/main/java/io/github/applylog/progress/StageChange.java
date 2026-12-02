package io.github.applylog.progress;

import java.time.OffsetDateTime;

/** 단계 이력. 단계·차수·결과는 바뀐 뒤 값이다. mailSubject는 근거 메일 제목(상세 화면 이력에 보여 준다). */
public record StageChange(long id, Stage stage, int round, Outcome outcome, ChangeSource source, Long mailEventId,
		String mailSubject, OffsetDateTime revertedAt, OffsetDateTime createdAt) {

	public Progress progress() {
		return new Progress(stage, round, outcome);
	}

}
