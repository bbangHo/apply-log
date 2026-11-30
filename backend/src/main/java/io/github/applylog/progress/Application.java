package io.github.applylog.progress;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** 지원 */
public record Application(long id, String companyName, String postingTitle, String postingUrl, LocalDate deadline,
		Stage stage, int round, Outcome outcome, OffsetDateTime updatedAt) {

	public Progress progress() {
		return new Progress(stage, round, outcome);
	}

}
