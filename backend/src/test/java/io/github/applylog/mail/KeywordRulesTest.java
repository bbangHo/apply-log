package io.github.applylog.mail;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.applylog.progress.MailCategory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// 메일은 모두 지어낸 것이다. 규칙 목록 자체는 임시값(#6)이라 여기서는 동작 방식만 본다.
class KeywordRulesTest {

	// BR-MAIL-02 (docs/규칙.md:65): 키워드 규칙에 걸린 메일은 그 분류로 정해진다.
	@ParameterizedTest
	@CsvSource({
			"[가짜상사] 지원서 접수 완료, '', RECEIVED",
			"전형 결과 안내, 백엔드 포지션 서류 전형에 합격하셨습니다., DOCUMENT_PASSED",
			"[가짜상사] 코딩테스트 안내, 링크로 응시해 주세요., CODING_TEST",
			"[가짜상사] 2차 면접 안내, 일시와 장소를 확인해 주세요., INTERVIEW",
			"결과 안내, 최종 합격하셨음을 알려드립니다., FINAL_PASSED",
			"결과 안내, 아쉽게도 이번에는 함께하지 못하게 되었습니다., REJECTED",
			"(광고) 이번 주 채용 소식, 구독해 주셔서 고맙습니다., IRRELEVANT",
	})
	void BR_MAIL_02_규칙에_걸리면_그_분류(String subject, String body, MailCategory expected) {
		assertThat(KeywordRules.classify(subject, body)).contains(expected);
	}

	// BR-MAIL-02: 띄어쓰기가 달라도 같은 표현이다.
	@Test
	void BR_MAIL_02_띄어쓰기는_보지_않는다() {
		assertThat(KeywordRules.classify("서류전형합격 안내", "")).contains(MailCategory.DOCUMENT_PASSED);
		assertThat(KeywordRules.classify("", "We decided to PURSUE OTHER candidates.")).contains(MailCategory.REJECTED);
	}

	// BR-MAIL-02: 뜻이 하나로 정해질 때만 규칙으로 분류한다. 두 분류에 걸리거나 안 걸리면 정하지 않는다.
	@Test
	void BR_MAIL_02_두_분류에_걸리거나_안_걸리면_정하지_않는다() {
		assertThat(KeywordRules.classify("서류 전형 합격 및 1차 면접 안내", "")).isEmpty();
		assertThat(KeywordRules.classify("안녕하세요", "테스트를 완료해 주세요.")).isEmpty();
	}

	// BR-PRG-07 (docs/규칙.md:49): 메일에 차수가 있으면 그 값을 쓴다.
	@ParameterizedTest
	@CsvSource(nullValues = "null", value = {
			"[가짜상사] 2차 면접 안내, '', 2",
			"면접 안내, 1차 직무 면접을 안내드립니다., 1",
			"면접 리마인드, 내일 면접입니다., null",
			"0차 면접 안내, '', null",
	})
	void BR_PRG_07_메일에_적힌_면접_차수(String subject, String body, Integer expected) {
		assertThat(KeywordRules.interviewRound(subject, body)).isEqualTo(expected);
	}

	@Test
	void 규칙_목록에는_모든_분류가_있다() {
		assertThat(KeywordRules.RULES).containsOnlyKeys(MailCategory.values());
	}

}
