package io.github.applylog.posting;

import java.time.LocalDate;

/** 저장할 공고. 미리보기 값을 사용자가 확인·수정한 것이다. */
public record NewPosting(String rawText, String companyName, String postingTitle, String postingUrl,
		LocalDate deadline) {
}
