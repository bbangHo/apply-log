package io.github.applylog.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmClients;
import io.github.applylog.llm.LlmReply;
import io.github.applylog.progress.MailCategory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 분류 모델 비교 도구(#4)의 집계만 본다. 메일은 모두 지어낸 것이다.
class ModelEvalTest {

	// 본문에 적힌 답을 그대로 돌려주는 가짜 LLM
	private static final LlmClient FAKE = new LlmClient() {
		@Override
		public String model() {
			return "fake";
		}

		@Override
		public LlmReply chatJson(String system, String user) {
			return new LlmReply(user.substring(user.indexOf("답=") + 2).strip(), null, null);
		}
	};

	@Test
	void 규칙_먼저_못_정하면_LLM으로_분류하고_집계한다(@TempDir Path dir) throws IOException {
		write(dir, "IRRELEVANT-01", "IRRELEVANT", "가짜상사 뉴스레터입니다.");
		write(dir, "REJECTED-01", "REJECTED", "답={\"category\": \"REJECTED\", \"confidence\": 0.9}");
		write(dir, "INTERVIEW-01", "INTERVIEW", "답={\"category\": \"DOCUMENT_PASSED\", \"confidence\": 0.95}");
		write(dir, "CODING_TEST-01", "CODING_TEST", "답={\"category\": \"CODING_TEST\", \"confidence\": 0.5}");
		write(dir, "RECEIVED-01", "RECEIVED", "답=모르겠다");

		List<ModelEval.Row> rows = ModelEval.run(ModelEval.readAll(dir),
				new LlmMailClassifier(LlmClients.withoutRecord(FAKE)), true);
		ModelEval.Summary s = ModelEval.Summary.of(rows);

		assertThat(s.total()).isEqualTo(5);
		assertThat(s.correct()).isEqualTo(3);
		assertThat(s.rule()).isEqualTo(1);
		assertThat(s.ruleCorrect()).isEqualTo(1);
		assertThat(s.llm()).isEqualTo(4);
		assertThat(s.llmCorrect()).isEqualTo(2);
		assertThat(s.noAnswer()).isEqualTo(1);
		assertThat(s.high()).isEqualTo(2);
		assertThat(s.highCorrect()).isEqualTo(1);
		assertThat(s.low()).isEqualTo(1);
		assertThat(s.lowCorrect()).isEqualTo(1);
		assertThat(s.wrongAuto()).isEqualTo(1); // INTERVIEW-01: 0.95로 틀림
		assertThat(s.maxMs()).isGreaterThanOrEqualTo(s.avgMs());

		String report = ModelEval.report("fake", rows);
		assertThat(report).contains("정확도: 3/5", "| INTERVIEW | 0 | 1 |", "INTERVIEW-01").doesNotContain("가짜상사");
	}

	private static void write(Path dir, String name, String answer, String body) throws IOException {
		Files.writeString(dir.resolve(name + ".txt"),
				"출처: 지어냄\n출처종류: 테스트\n정답: " + answer + "\n메모: -\n\n" + body + "\n");
	}

}
