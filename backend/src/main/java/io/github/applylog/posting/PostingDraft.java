package io.github.applylog.posting;

import java.time.LocalDate;

/** 공고 원문에서 뽑은 값. manualInput이 true면 LLM이 실패했거나 회사·제목을 못 뽑아 직접 입력으로 안내한다. */
public record PostingDraft(String companyName, String postingTitle, LocalDate deadline, boolean manualInput) {

	static final PostingDraft MANUAL = new PostingDraft(null, null, null, true);

}
