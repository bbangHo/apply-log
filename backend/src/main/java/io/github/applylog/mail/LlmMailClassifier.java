package io.github.applylog.mail;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

import io.github.applylog.llm.LlmException;
import io.github.applylog.llm.LlmPurpose;
import io.github.applylog.llm.LlmService;
import io.github.applylog.progress.MailCategory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 키워드 규칙으로 못 정한 메일을 LLM으로 분류한다 (BR-MAIL-02). 호출 기록은 LlmService가 남긴다 (BR-LLM-01). */
@Component
class LlmMailClassifier {

	// shortcut: #7(PostingService.MAX_CHARS)과 같은 이유로 앞 4000자만 보낸다. Ollama num_ctx를 늘리면 키운다.
	static final int MAX_CHARS = 4000;

	private static final String PROMPT = """
			채용 관련 메일 하나를 분류한다.
			다음 JSON만 답한다: {"category": 분류값, "confidence": 0~1 사이 숫자}
			분류값은 다음 중 하나다.
			- RECEIVED: 지원서 접수 확인
			- DOCUMENT_PASSED: 서류 전형 합격
			- CODING_TEST: 코딩테스트·과제 안내
			- INTERVIEW: 면접 안내
			- FINAL_PASSED: 최종 합격
			- REJECTED: 불합격
			- IRRELEVANT: 지원 진행과 상관없는 메일(뉴스레터, 채용 광고 등)
			한 메일에 여러 내용이 있으면 이 메일이 처음 알리는 전형 결과로 고른다.
			- 서류 합격을 알리면서 면접 일정을 함께 안내하면 DOCUMENT_PASSED다. 서류 결과 없이 면접 일정만 안내하면 INTERVIEW다.
			- 불합격을 알리면 "이력서를 보관하겠다", "다른 자리가 생기면 연락하겠다" 같은 말이 있어도 REJECTED다. 영어 메일도 같다.
			- '합격' 단어 없이 입사 제안(오퍼)을 하면 FINAL_PASSED다.
			confidence는 이 분류가 맞을 가능성이다. 애매하면 낮게 준다.""";

	private final LlmService llm;

	LlmMailClassifier(LlmService llm) {
		this.llm = llm;
	}

	/** @return LLM 실패·JSON 아님·모르는 분류값·확신도 없음이면 빈 값 (부르는 쪽이 확인함으로 보낸다) */
	Optional<Classification> classify(long userId, long mailEventId, Mail mail) {
		String text = "제목: " + mail.subject() + "\n발신자: " + mail.fromName() + "\n\n" + mail.body();
		try {
			return parse(llm.askJson(userId, LlmPurpose.MAIL_CLASSIFY, mailEventId, PROMPT,
					text.substring(0, Math.min(text.length(), MAX_CHARS))));
		}
		catch (LlmException e) {
			return Optional.empty();
		}
	}

	static Optional<Classification> parse(String answer) {
		// 코드 블록(```json)으로 감싸 답하는 모델이 있어 바깥 중괄호 사이만 읽는다 (#7과 같음)
		int from = answer.indexOf('{');
		int to = answer.lastIndexOf('}');
		if (from < 0 || to < from) {
			return Optional.empty();
		}
		JsonNode json;
		try {
			json = JsonMapper.shared().readTree(answer.substring(from, to + 1));
		}
		catch (JacksonException e) {
			return Optional.empty();
		}
		JsonNode category = json.get("category");
		JsonNode confidence = json.get("confidence");
		if (category == null || !category.isString() || confidence == null || !confidence.isNumber()) {
			return Optional.empty();
		}
		MailCategory parsed;
		try {
			parsed = MailCategory.valueOf(category.asString().strip());
		}
		catch (IllegalArgumentException e) {
			return Optional.empty();
		}
		// 저장 칸(NUMERIC(3,2))과 판정이 어긋나지 않게 소수 둘째 자리 아래는 버린다. 0.799는 0.79라 확인함 (BR-MAIL-03)
		BigDecimal value = confidence.decimalValue().setScale(2, RoundingMode.DOWN);
		if (value.signum() < 0 || value.compareTo(BigDecimal.ONE) > 0) {
			return Optional.empty();
		}
		return Optional.of(new Classification(parsed, value));
	}

	record Classification(MailCategory category, BigDecimal confidence) {

		/** BR-MAIL-03: 0.80 이상이면 자동 반영 */
		static final BigDecimal THRESHOLD = new BigDecimal("0.80");

		boolean confident() {
			return confidence.compareTo(THRESHOLD) >= 0;
		}

	}

}
