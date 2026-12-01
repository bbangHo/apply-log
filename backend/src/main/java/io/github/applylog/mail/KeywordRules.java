package io.github.applylog.mail;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.applylog.progress.MailCategory;

/**
 * 키워드 규칙 분류 (BR-MAIL-02). 규칙 목록은 이 파일에만 둔다.
 * 뜻이 하나로 정해지는 표현만 넣는다. 비교할 때 양쪽에서 공백을 빼고 영문은 소문자로 바꾼다.
 */
final class KeywordRules {

	// 수집 메일 28통에서 뽑아 2026-12-01 사용자가 확정했다 (#6). 같은 메일로 재서 실제 정확도는 아직 모른다.
	static final Map<MailCategory, List<String>> RULES = new EnumMap<>(Map.of(
			MailCategory.RECEIVED, List.of("지원서 접수 완료"),
			MailCategory.DOCUMENT_PASSED, List.of("서류 전형 합격", "서류 전형에 합격"),
			MailCategory.CODING_TEST, List.of("코딩테스트 안내", "과제 전형 안내"),
			// 리마인드·접속 안내처럼 이미 잡힌 면접을 다시 알리는 메일은 넣지 않는다. 차수가 없으면 현재 차수 + 1로 올라간다 (BR-PRG-07).
			MailCategory.INTERVIEW, List.of("차 면접 안내"),
			MailCategory.FINAL_PASSED, List.of("최종 합격하셨", "최종 면접에서 합격하셨", "최종 합류를 제안", "입사 제안"),
			MailCategory.REJECTED, List.of("함께하지 못하게", "좋은 소식을 전하지 못하게", "합격 소식을 전해드릴 수 없게",
					"합격 소식을 전해드리지 못하게", "최종 합류로 이어지지 못하게", "pursue other candidates"),
			MailCategory.IRRELEVANT, List.of("(광고)", "뉴스레터", "수신거부")));

	// "2차 면접", "1차 직무 면접". 차수는 1 이상이어야 해서 0으로 시작하지 않는 한두 자리만 받는다.
	private static final Pattern ROUND = Pattern.compile("(?<!\\d)([1-9]\\d?)\\s*차\\s*(?:\\S+\\s+)?면접");

	private KeywordRules() {
	}

	/** 한 분류의 규칙만 걸리면 그 분류. 하나도 안 걸리거나 두 분류 이상 걸리면 규칙으로 정하지 못한 것이다. */
	static Optional<MailCategory> classify(String subject, String body) {
		String text = squash(subject + "\n" + body);
		List<MailCategory> hits = RULES.entrySet().stream()
			.filter(e -> e.getValue().stream().anyMatch(k -> text.contains(squash(k))))
			.map(Map.Entry::getKey)
			.toList();
		return hits.size() == 1 ? Optional.of(hits.get(0)) : Optional.empty();
	}

	/** 메일에 적힌 면접 차수. 없으면 null (BR-PRG-07) */
	static Integer interviewRound(String subject, String body) {
		Matcher m = ROUND.matcher(subject + "\n" + body);
		return m.find() ? Integer.valueOf(m.group(1)) : null;
	}

	private static String squash(String s) {
		return s.replaceAll("\\s+", "").toLowerCase();
	}

}
