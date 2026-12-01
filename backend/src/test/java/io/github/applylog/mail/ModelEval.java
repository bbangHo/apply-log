package io.github.applylog.mail;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmClients;
import io.github.applylog.llm.LlmException;
import io.github.applylog.progress.MailCategory;

/**
 * 분류 모델 비교 도구 (#4). 앱과 같은 흐름(키워드 규칙 → 못 정하면 LlmMailClassifier)으로 평가 메일을 분류해 모델별 결과를 낸다.
 * LLM 서버가 필요해 테스트가 아니라 따로 실행한다: ./gradlew modelEval --args="--url=..." (docs/모델-비교-실행.md)
 * 출력에는 파일 이름과 숫자만 넣는다. 메일 내용(실제 개인 메일)은 넣지 않는다.
 */
final class ModelEval {

	static final List<String> DEFAULT_MODELS = List.of("qwen3:8b", "qwen3:30b-a3b-q4_K_M");

	/** 평가 메일 한 통. 파일 머리의 "정답: 분류" 줄이 정답이다. */
	record Sample(String name, MailCategory answer, Mail mail) {
	}

	/** @param got 분류 결과. LLM 실패·답 형식 오류면 null
	 * @param confidence LLM 확신도. 규칙으로 정했거나 답이 없으면 null */
	record Row(String name, MailCategory answer, MailCategory got, boolean byRule, BigDecimal confidence, long ms) {

		boolean correct() {
			return answer == got;
		}

		/** 앱에서 확인함을 거치지 않고 반영되는가: 규칙 분류, 또는 LLM 확신도 0.80 이상 (BR-MAIL-02, BR-MAIL-03) */
		boolean auto() {
			return byRule || (confidence != null
					&& new LlmMailClassifier.Classification(got, confidence).confident());
		}

	}

	record Summary(int total, int correct, int rule, int ruleCorrect, int llm, int llmCorrect, int noAnswer,
			int high, int highCorrect, int low, int lowCorrect, int wrongAuto, long avgMs, long maxMs) {

		static Summary of(List<Row> rows) {
			List<Row> llm = rows.stream().filter(r -> !r.byRule()).toList();
			List<Row> high = llm.stream().filter(r -> r.confidence() != null && r.auto()).toList();
			List<Row> low = llm.stream().filter(r -> r.confidence() != null && !r.auto()).toList();
			return new Summary(rows.size(), count(rows), rows.size() - llm.size(), count(rows) - count(llm),
					llm.size(), count(llm), (int) llm.stream().filter(r -> r.got() == null).count(), high.size(),
					count(high), low.size(), count(low),
					(int) rows.stream().filter(r -> r.auto() && !r.correct()).count(),
					Math.round(llm.stream().mapToLong(Row::ms).average().orElse(0)),
					llm.stream().mapToLong(Row::ms).max().orElse(0));
		}

		private static int count(List<Row> rows) {
			return (int) rows.stream().filter(Row::correct).count();
		}

	}

	private ModelEval() {
	}

	public static void main(String[] args) throws IOException {
		Map<String, String> opt = new HashMap<>();
		for (String a : args) {
			String[] kv = a.replaceFirst("^--", "").split("=", 2);
			opt.put(kv[0], kv.length == 2 ? kv[1] : "");
		}
		String url = opt.get("url");
		if (url == null || url.isBlank()) {
			fail("--url이 없다. 예: --url=http://192.168.0.10:11434/v1 (데스크톱 IP, scripts/desktop/ollama-setup.ps1 마지막 줄)");
		}
		Path dir = Path.of(opt.getOrDefault("mails", "private/mails/collected")).toAbsolutePath();
		Path out = Path.of(opt.getOrDefault("out", "private/eval")).toAbsolutePath();
		List<String> models = opt.containsKey("models") ? List.of(opt.get("models").split(",")) : DEFAULT_MODELS;
		boolean allLlm = opt.containsKey("all-llm");
		List<Sample> samples = readAll(dir);

		List<String> lines = new ArrayList<>();
		for (String model : models) {
			LlmClient client = LlmClients.openAi(url, model.strip(), Duration.ofMinutes(5));
			System.out.println("[" + model + "] 모델을 메모리에 올리는 중 (첫 호출은 시간 측정에서 뺀다)");
			try {
				client.chatJson("다음 JSON만 답한다: {\"ok\": true}", "확인");
			}
			catch (LlmException e) {
				fail("LLM 서버에 연결하지 못했거나 모델 " + model + "이 없다 (" + url + ").\n  원인: " + e.getMessage()
						+ "\n  확인: 데스크톱 Ollama가 켜져 있는가, 주소의 IP가 맞는가, 데스크톱에서 ollama list에 모델이 있는가."
						+ "\n  연결만 따로 보려면: node scripts/check-llm.mjs --url=" + url + " --model=" + model);
			}
			List<Row> rows = run(samples, new LlmMailClassifier(LlmClients.withoutRecord(client)), !allLlm);
			String report = report(model + (allLlm ? " (규칙 없이 전부 LLM)" : ""), rows);
			System.out.println(report);
			Files.createDirectories(out);
			Path file = out.resolve(model.strip().replaceAll("[^A-Za-z0-9._-]", "_") + (allLlm ? "-전부LLM" : "") + "-"
					+ LocalDate.now() + ".md");
			Files.writeString(file, report);
			System.out.println("저장: " + file);
			lines.add(summaryLine(model + (allLlm ? " (전부 LLM)" : ""), Summary.of(rows)));
		}
		System.out.println("\n## 모델 비교\n\n" + SUMMARY_HEADER + String.join("\n", lines));
	}

	/**
	 * 앱 흐름(MailProcessor.process)과 같게 규칙 먼저, 못 정하면 LLM. 시간은 LLM 메일만 잰다.
	 * @param rules false면 규칙을 건너뛰고 모든 메일을 LLM으로 보낸다 (규칙이 같은 28통에서 뽑혀 LLM 메일이 적어서)
	 */
	static List<Row> run(List<Sample> samples, LlmMailClassifier classifier, boolean rules) {
		List<Row> rows = new ArrayList<>();
		for (Sample s : samples) {
			Optional<MailCategory> rule = rules ? KeywordRules.classify(s.mail().subject(), s.mail().body())
					: Optional.empty();
			if (rule.isPresent()) {
				rows.add(new Row(s.name(), s.answer(), rule.get(), true, null, 0));
				continue;
			}
			long start = System.nanoTime();
			var got = classifier.classify(0, 0, s.mail());
			long ms = (System.nanoTime() - start) / 1_000_000;
			rows.add(new Row(s.name(), s.answer(), got.map(LlmMailClassifier.Classification::category).orElse(null),
					false, got.map(LlmMailClassifier.Classification::confidence).orElse(null), ms));
			System.out.printf("  %s: %s (%d ms)%n", s.name(), got.isEmpty() ? "답 없음" : rows.getLast().got(), ms);
		}
		return rows;
	}

	static String report(String model, List<Row> rows) {
		Summary s = Summary.of(rows);
		StringBuilder b = new StringBuilder();
		b.append("# 분류 평가: ").append(model).append(" (").append(LocalDate.now()).append(")\n\n");
		b.append("- 정확도: ").append(s.correct()).append('/').append(s.total()).append(pct(s.correct(), s.total())).append('\n');
		b.append("- 규칙으로 정함: ").append(s.rule()).append("통, 정답 ").append(s.ruleCorrect()).append('\n');
		b.append("- LLM으로 감: ").append(s.llm()).append("통, 정답 ").append(s.llmCorrect())
			.append(pct(s.llmCorrect(), s.llm())).append(", 답 없음(실패·형식 오류) ").append(s.noAnswer()).append('\n');
		b.append("- 한 통 처리 시간(LLM 메일): 평균 ").append(sec(s.avgMs())).append(", 최대 ").append(sec(s.maxMs())).append('\n');
		b.append("- 확신도 0.80 이상: ").append(s.high()).append("개 중 정답 ").append(s.highCorrect()).append('\n');
		b.append("- 확신도 0.80 미만: ").append(s.low()).append("개 중 정답 ").append(s.lowCorrect()).append('\n');
		b.append("- 0.80 기준 자동 반영 시 오반영: ").append(s.wrongAuto()).append("통 (규칙 오답 포함)\n\n");

		b.append("## 혼동 (행: 정답, 열: 결과)\n\n| 정답 \\ 결과 |");
		for (MailCategory c : MailCategory.values()) {
			b.append(' ').append(c).append(" |");
		}
		b.append(" 답 없음 |\n|---|").append("---|".repeat(MailCategory.values().length + 1)).append('\n');
		for (MailCategory answer : MailCategory.values()) {
			b.append("| ").append(answer).append(" |");
			for (MailCategory got : MailCategory.values()) {
				b.append(' ').append(rows.stream().filter(r -> r.answer() == answer && r.got() == got).count()).append(" |");
			}
			b.append(' ').append(rows.stream().filter(r -> r.answer() == answer && r.got() == null).count()).append(" |\n");
		}

		b.append("\n## 메일별\n\n| 파일 | 정답 | 결과 | 방식 | 확신도 | 시간 | 맞음 |\n|---|---|---|---|---|---|---|\n");
		for (Row r : rows) {
			b.append("| ").append(r.name()).append(" | ").append(r.answer()).append(" | ")
				.append(r.got() == null ? "답 없음" : r.got()).append(" | ").append(r.byRule() ? "규칙" : "LLM").append(" | ")
				.append(r.confidence() == null ? "-" : r.confidence()).append(" | ")
				.append(r.byRule() ? "-" : sec(r.ms())).append(" | ").append(r.correct() ? "O" : "X").append(" |\n");
		}
		return b.toString();
	}

	static final String SUMMARY_HEADER = "| 모델 | 정확도 | LLM 메일 정확도 | 평균 | 최대 | 0.80 이상(정답) | 오반영 |\n|---|---|---|---|---|---|---|\n";

	static String summaryLine(String model, Summary s) {
		return "| %s | %d/%d%s | %d/%d | %s | %s | %d(%d) | %d |".formatted(model, s.correct(), s.total(),
				pct(s.correct(), s.total()), s.llmCorrect(), s.llm(), sec(s.avgMs()), sec(s.maxMs()), s.high(),
				s.highCorrect(), s.wrongAuto());
	}

	/** 파일 머리(빈 줄 전까지 "키: 값" 줄)의 "정답"과 빈 줄 뒤 본문을 읽는다. 파일에 제목·발신자 칸이 없어 본문만 쓴다. */
	static Sample read(Path file) throws IOException {
		String name = file.getFileName().toString().replaceFirst("\\.txt$", "");
		String text = Files.readString(file).replace("\r\n", "\n").replaceFirst("^﻿", "");
		int blank = text.indexOf("\n\n");
		if (blank < 0) {
			throw new IllegalArgumentException(name + ": 머리와 본문 사이 빈 줄이 없다");
		}
		String answer = text.substring(0, blank).lines()
			.filter(l -> l.startsWith("정답:"))
			.map(l -> l.substring("정답:".length()).strip())
			.findFirst()
			.orElseThrow(() -> new IllegalArgumentException(name + ": '정답: <분류>' 줄이 없다"));
		MailCategory category;
		try {
			category = MailCategory.valueOf(answer);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(name + ": 모르는 정답 '" + answer + "'");
		}
		return new Sample(name, category, new Mail(name, "", "", "", text.substring(blank + 2), OffsetDateTime.now()));
	}

	static List<Sample> readAll(Path dir) throws IOException {
		if (!Files.isDirectory(dir)) {
			fail("평가 메일 폴더가 없다: " + dir + "\n  --mails=<폴더>로 넘길 것 (기본 private/mails/collected, 레포 루트 기준)");
		}
		List<Path> files;
		try (Stream<Path> s = Files.list(dir)) {
			files = s.filter(p -> p.toString().endsWith(".txt")).sorted().toList();
		}
		if (files.isEmpty()) {
			fail("평가 메일 폴더에 .txt 파일이 없다: " + dir);
		}
		List<Sample> samples = new ArrayList<>();
		for (Path f : files) {
			try {
				samples.add(read(f));
			}
			catch (IllegalArgumentException e) {
				fail("평가 메일 형식 오류: " + e.getMessage());
			}
		}
		return samples;
	}

	private static String pct(int n, int total) {
		return total == 0 ? "" : " (%.1f%%)".formatted(100.0 * n / total);
	}

	private static String sec(long ms) {
		return "%.1f초".formatted(ms / 1000.0);
	}

	private static void fail(String message) {
		System.err.println("[평가 중단] " + message);
		System.exit(1);
	}

}
