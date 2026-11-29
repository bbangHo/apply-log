package io.github.applylog.progress;

import java.time.LocalDate;

/** 지원 등록 입력. stage가 없으면 관심 (BR-APP-01) */
public record NewApplication(String companyName, String postingTitle, String postingUrl, LocalDate deadline,
		Stage stage) {

	ApplicationInfo info() {
		return new ApplicationInfo(companyName, postingTitle, postingUrl, deadline);
	}

}
