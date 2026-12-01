package io.github.applylog.posting;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

import io.github.applylog.llm.LlmException;
import io.github.applylog.llm.LlmPurpose;
import io.github.applylog.llm.LlmService;
import io.github.applylog.progress.Application;
import io.github.applylog.progress.ApplicationInfo;
import io.github.applylog.progress.ApplicationService;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 공고 붙여넣기: LLM 미리보기와 저장 (BR-PST-01). */
@Service
public class PostingService {

	// shortcut: Ollama 기본 문맥(4096 토큰)을 넘으면 앞쪽(지시문)이 잘린다. 회사·제목은 보통 앞에 있어 앞부분만 보낸다.
	// 긴 공고에서 마감일을 자주 놓치면 Ollama num_ctx를 늘리고 이 값을 키운다.
	static final int MAX_CHARS = 4000;

	private static final String PROMPT = """
			채용 공고 원문에서 회사 이름, 공고 제목, 마감일을 뽑는다.
			다음 JSON만 답한다: {"companyName": 문자열 또는 null, "postingTitle": 문자열 또는 null, "deadline": "YYYY-MM-DD" 또는 null}
			- 원문에 없는 값은 지어내지 말고 null로 둔다.
			- 상시 채용, 채용 시 마감처럼 날짜가 없으면 deadline은 null이다.
			- 마감일에 연도가 없으면 오늘(%s) 이후 가장 가까운 날짜로 본다.""";

	private final LlmService llm;

	private final ApplicationService applications;

	public PostingService(LlmService llm, ApplicationService applications) {
		this.llm = llm;
		this.applications = applications;
	}

	/** 아무것도 저장하지 않는다. LLM 호출 기록만 남는다 (BR-LLM-01). */
	public PostingDraft parse(long userId, String rawText) {
		if (rawText == null || rawText.isBlank()) {
			throw new IllegalArgumentException("공고 원문이 비었다");
		}
		String text = rawText.strip();
		String system = PROMPT.formatted(LocalDate.now(ZoneId.of("Asia/Seoul")));
		try {
			String answer = llm.askJson(userId, LlmPurpose.POSTING_PARSE, null, system,
					text.substring(0, Math.min(text.length(), MAX_CHARS)));
			return draft(answer);
		}
		catch (LlmException e) {
			return PostingDraft.MANUAL;
		}
	}

	public Application save(long userId, NewPosting input) {
		return applications.registerPasted(userId,
				new ApplicationInfo(input.companyName(), input.postingTitle(), input.postingUrl(), input.deadline()),
				input.rawText());
	}

	/** 답이 JSON이 아니면 직접 입력. 회사·제목 중 하나라도 없으면 뽑은 값은 채워 두고 직접 입력으로 안내한다. */
	static PostingDraft draft(String answer) {
		JsonNode json;
		try {
			// 코드 블록(```json)으로 감싸 답하는 모델이 있어 바깥 중괄호 사이만 읽는다
			int from = answer.indexOf('{');
			int to = answer.lastIndexOf('}');
			if (from < 0 || to < from) {
				return PostingDraft.MANUAL;
			}
			json = JsonMapper.shared().readTree(answer.substring(from, to + 1));
		}
		catch (JacksonException e) {
			return PostingDraft.MANUAL;
		}
		String company = text(json, "companyName");
		String title = text(json, "postingTitle");
		LocalDate deadline = null;
		String rawDeadline = text(json, "deadline");
		if (rawDeadline != null) {
			try {
				deadline = LocalDate.parse(rawDeadline);
			}
			catch (DateTimeParseException e) {
				// 마감일만 버리고 나머지는 쓴다
			}
		}
		return new PostingDraft(company, title, deadline, company == null || title == null);
	}

	private static String text(JsonNode json, String field) {
		JsonNode node = json.get(field);
		if (node == null || !node.isString()) {
			return null;
		}
		String value = node.asString().strip();
		return value.isEmpty() || value.equalsIgnoreCase("null") ? null : value;
	}

}
