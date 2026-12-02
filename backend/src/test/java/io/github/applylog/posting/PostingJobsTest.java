package io.github.applylog.posting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.LocalDate;
import java.util.NoSuchElementException;

import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmClients;
import io.github.applylog.llm.LlmReply;
import io.github.applylog.progress.Application;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.Stage;
import io.github.applylog.progress.TestDb;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// 공고로 지원 추가를 뒤에서 분석한다 (BR-PST-02). executor를 바로 실행으로 바꿔 끝난 상태를 본다.
class PostingJobsTest {

	static final String POSTING = "[가나소프트] 플랫폼팀 백엔드 개발자 채용\n자격 요건: Java, Spring 경험\n"
			+ "우대 사항: Kubernetes 운영 경험\n전형: 서류, 코딩테스트, 면접 2회\n마감: 2026년 12월 10일까지 지원해 주세요.";

	static final String FOUND = "{\"companyName\":\"가나소프트\",\"postingTitle\":\"플랫폼팀 백엔드 개발자\",\"deadline\":\"2026-12-10\"}";

	long user;

	String llmAnswer;

	String page;

	ApplicationService applications;

	PostingJobs jobs;

	@BeforeAll
	static void docker() {
		assumeTrue(TestDb.dockerAvailable(), "Docker가 없어 DB 테스트를 건너뛴다");
	}

	@BeforeEach
	void setUp() {
		user = TestDb.newUser();
		llmAnswer = FOUND;
		page = POSTING;
		LlmClient llm = new LlmClient() {
			@Override
			public String model() {
				return "fake";
			}

			@Override
			public LlmReply chatJson(String system, String user) {
				return new LlmReply(llmAnswer, 1, 1);
			}
		};
		PostingFetcher fetcher = new PostingFetcher() {
			@Override
			public String fetchText(String url) {
				if (page == null) {
					throw new PostingFetchException("공고 페이지가 403 응답을 줬어요.");
				}
				return page;
			}
		};
		applications = new ApplicationService(TestDb.jdbc());
		jobs = new PostingJobs(TestDb.jdbc(), new PostingService(LlmClients.withoutRecord(llm), applications), fetcher,
				Runnable::run);
	}

	Application app(long id) {
		return applications.list(user).stream().filter(a -> a.id() == id).findFirst().orElseThrow();
	}

	@Test // BR-PST-02, BR-PST-01
	void 공고_글로_추가하면_분석해_관심_단계_지원을_만든다() {
		PostingJob job = jobs.start(user, null, POSTING);

		assertThat(job.status()).isEqualTo(PostingJob.Status.DONE);
		Application app = app(job.applicationId());
		assertThat(app.companyName()).isEqualTo("가나소프트");
		assertThat(app.postingTitle()).isEqualTo("플랫폼팀 백엔드 개발자");
		assertThat(app.deadline()).isEqualTo(LocalDate.of(2026, 12, 10));
		assertThat(app.stage()).isEqualTo(Stage.INTERESTED);
	}

	@Test // BR-URL-01
	void 링크로_추가하면_페이지를_읽고_링크를_공고에_남긴다() {
		PostingJob job = jobs.start(user, "https://careers.example.com/jobs/1", null);

		assertThat(job.status()).isEqualTo(PostingJob.Status.DONE);
		assertThat(app(job.applicationId()).postingUrl())
			.isEqualTo("https://careers.example.com/jobs/1");
	}

	@Test // BR-PST-02
	void 링크를_못_읽으면_공고_글을_받아_다시_분석한다() {
		page = null;

		PostingJob failed = jobs.start(user, "https://careers.example.com/jobs/1", null);

		assertThat(failed.status()).isEqualTo(PostingJob.Status.NEEDS_TEXT);
		assertThat(failed.detail()).contains("403");
		PostingJob retried = jobs.supplyText(user, failed.id(), POSTING);
		assertThat(retried.status()).isEqualTo(PostingJob.Status.DONE);
		assertThat(app(retried.applicationId()).postingUrl())
			.isEqualTo("https://careers.example.com/jobs/1");
	}

	@Test // BR-URL-02
	void 페이지에서_글자를_거의_못_뽑으면_등록하지_않는다() {
		page = "로그인이 필요합니다";

		PostingJob job = jobs.start(user, "https://careers.example.com/jobs/1", null);

		assertThat(job.status()).isEqualTo(PostingJob.Status.NEEDS_TEXT);
		assertThat(job.applicationId()).isNull();
	}

	@Test // BR-PST-02
	void 회사_이름이나_공고_제목을_못_찾으면_직접_입력을_안내한다() {
		llmAnswer = "{\"companyName\":null,\"postingTitle\":\"백엔드\",\"deadline\":null}";

		PostingJob job = jobs.start(user, null, POSTING);

		assertThat(job.status()).isEqualTo(PostingJob.Status.NEEDS_INPUT);
		assertThat(job.applicationId()).isNull();
	}

	@Test
	void 마감일을_못_찾아도_지원은_만든다() {
		llmAnswer = "{\"companyName\":\"가나소프트\",\"postingTitle\":\"백엔드\",\"deadline\":null}";

		PostingJob job = jobs.start(user, null, POSTING);

		assertThat(job.status()).isEqualTo(PostingJob.Status.DONE);
		assertThat(app(job.applicationId()).deadline()).isNull();
	}

	@Test
	void 링크와_공고_글이_모두_없거나_http가_아니면_400() {
		assertThatThrownBy(() -> jobs.start(user, " ", null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> jobs.start(user, "file:///etc/passwd", null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void 끝난_작업에는_공고_글을_다시_넣을_수_없다() {
		PostingJob done = jobs.start(user, null, POSTING);

		assertThatThrownBy(() -> jobs.supplyText(user, done.id(), POSTING)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 작업을_지워도_만든_지원은_남는다() {
		PostingJob done = jobs.start(user, null, POSTING);

		jobs.dismiss(user, done.id());

		assertThat(jobs.list(user)).isEmpty();
		assertThat(app(done.applicationId())).isNotNull();
	}

	@Test // BR-USR-01, I5
	void 다른_사용자의_작업은_보이지_않는다() {
		PostingJob mine = jobs.start(user, null, POSTING);
		long stranger = TestDb.newUser();

		assertThat(jobs.list(stranger)).isEmpty();
		assertThatThrownBy(() -> jobs.find(stranger, mine.id())).isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> jobs.dismiss(stranger, mine.id())).isInstanceOf(NoSuchElementException.class);
	}

}
