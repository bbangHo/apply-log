package io.github.applylog.posting;

import java.time.OffsetDateTime;

/**
 * 공고 분석 작업 (BR-PST-02). 칸반은 끝나지 않은 작업을 '분석 중'·'확인 필요' 카드로 보여 준다.
 * @param applicationId 분석이 끝나 만든 지원 (DONE일 때)
 * @param detail 실패 이유 (NEEDS_TEXT, NEEDS_INPUT일 때)
 */
public record PostingJob(long id, String url, Status status, String detail, Long applicationId,
		OffsetDateTime createdAt) {

	public enum Status {

		/** 읽고 분석하는 중 */
		ANALYZING,
		/** 지원을 만들었다 */
		DONE,
		/** 링크를 읽지 못했다. 공고 글을 받아야 한다 (BR-URL-02) */
		NEEDS_TEXT,
		/** 회사 이름·공고 제목을 찾지 못했거나 LLM이 실패했다. 공고 글을 다시 받거나 직접 입력한다 */
		NEEDS_INPUT

	}

}
