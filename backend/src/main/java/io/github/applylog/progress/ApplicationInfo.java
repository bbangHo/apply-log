package io.github.applylog.progress;

import java.time.LocalDate;

/** 지원의 회사·공고 정보. 공고 제목이 없으면 공고가 없는 지원이다. */
public record ApplicationInfo(String companyName, String postingTitle, String postingUrl, LocalDate deadline) {
}
