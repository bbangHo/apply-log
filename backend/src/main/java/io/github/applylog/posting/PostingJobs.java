package io.github.applylog.posting;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import io.github.applylog.progress.Application;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * 공고로 지원 추가 (BR-PST-02). 받은 즉시 작업을 만들어 돌려주고, 링크 읽기·LLM 분석은 뒤에서 한다.
 * 분석이 끝나면 공고 붙여넣기 등록(BR-PST-01)으로 지원을 만든다.
 */
@Service
public class PostingJobs {

	private static final Logger log = LoggerFactory.getLogger(PostingJobs.class);

	// shortcut: BR-URL-02의 "비어 있다" 기준을 100자로 잠정했다(docs/규칙.md 미정). 실제 공고로 재 보고 바꾼다.
	static final int MIN_TEXT_CHARS = 100;

	private static final RowMapper<PostingJob> JOB = (rs, i) -> new PostingJob(rs.getLong("id"), rs.getString("url"),
			PostingJob.Status.valueOf(rs.getString("status")), rs.getString("detail"),
			rs.getObject("application_id", Long.class), rs.getObject("created_at", OffsetDateTime.class));

	private final JdbcClient db;

	private final PostingService postings;

	private final PostingFetcher fetcher;

	private final Executor executor;

	@Autowired
	public PostingJobs(JdbcClient db, PostingService postings, PostingFetcher fetcher) {
		// LLM은 한 번에 하나씩 부르는 게 빠르다(같은 GPU). 앱이 꺼질 때 기다리지 않게 데몬 스레드로 둔다.
		this(db, postings, fetcher,
				Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("posting-job").factory()));
	}

	/** 테스트는 바로 실행하는 executor를 넣는다. */
	PostingJobs(JdbcClient db, PostingService postings, PostingFetcher fetcher, Executor executor) {
		this.db = db;
		this.postings = postings;
		this.fetcher = fetcher;
		this.executor = executor;
	}

	/** 링크나 공고 글 중 하나는 있어야 한다. 둘 다 있으면 공고 글을 쓰고 링크는 공고에 남긴다. */
	public PostingJob start(long userId, String url, String rawText) {
		boolean hasUrl = url != null && !url.isBlank();
		boolean hasText = rawText != null && !rawText.isBlank();
		if (!hasUrl && !hasText) {
			throw new IllegalArgumentException("공고 링크나 공고 글이 필요하다");
		}
		String link = hasUrl ? PostingFetcher.parse(url).toString() : null;
		long id = db.sql("""
				INSERT INTO posting_jobs (user_id, url, raw_text, status) VALUES (?, ?, ?, 'ANALYZING') RETURNING id""")
			.params(userId, link, hasText ? rawText.strip() : null)
			.query(Long.class)
			.single();
		submit(userId, id);
		return find(userId, id);
	}

	/** 읽지 못한 작업에 공고 글을 받아 다시 분석한다. */
	public PostingJob supplyText(long userId, long jobId, String rawText) {
		if (rawText == null || rawText.isBlank()) {
			throw new IllegalArgumentException("공고 글이 비었다");
		}
		PostingJob job = find(userId, jobId);
		if (job.status() == PostingJob.Status.ANALYZING || job.status() == PostingJob.Status.DONE) {
			throw new IllegalStateException("분석 중이거나 끝난 작업이다");
		}
		db.sql("""
				UPDATE posting_jobs SET raw_text = ?, status = 'ANALYZING', detail = NULL, updated_at = now()
				WHERE id = ?""").params(rawText.strip(), jobId).update();
		submit(userId, jobId);
		return find(userId, jobId);
	}

	/** 최근 것부터. 화면이 결과를 본 작업은 dismiss로 지운다. */
	public List<PostingJob> list(long userId) {
		return db.sql("SELECT * FROM posting_jobs WHERE user_id = ? ORDER BY created_at DESC, id DESC")
			.param(userId)
			.query(JOB)
			.list();
	}

	public PostingJob find(long userId, long jobId) {
		return db.sql("SELECT * FROM posting_jobs WHERE id = ? AND user_id = ?")
			.params(jobId, userId)
			.query(JOB)
			.optional()
			.orElseThrow(() -> new NoSuchElementException("공고 분석 작업이 없다: " + jobId));
	}

	/** 작업만 지운다. 만든 지원은 남는다. */
	public void dismiss(long userId, long jobId) {
		if (db.sql("DELETE FROM posting_jobs WHERE id = ? AND user_id = ?").params(jobId, userId).update() == 0) {
			throw new NoSuchElementException("공고 분석 작업이 없다: " + jobId);
		}
	}

	/** 앱이 분석 중에 꺼졌으면 켤 때 이어서 한다. */
	@EventListener(ApplicationReadyEvent.class)
	void resume() {
		db.sql("SELECT user_id, id FROM posting_jobs WHERE status = 'ANALYZING'")
			.query((rs, i) -> new long[] { rs.getLong(1), rs.getLong(2) })
			.list()
			.forEach(job -> submit(job[0], job[1]));
	}

	private void submit(long userId, long jobId) {
		executor.execute(() -> run(userId, jobId));
	}

	void run(long userId, long jobId) {
		try {
			analyze(userId, jobId);
		}
		catch (RuntimeException e) {
			log.warn("공고 분석 작업 {} 실패", jobId, e);
			mark(jobId, PostingJob.Status.NEEDS_INPUT, "분석하다 멈췄어요. 공고 글을 넣어 다시 시도해 주세요.");
		}
	}

	private void analyze(long userId, long jobId) {
		String url = find(userId, jobId).url();
		String text = rawText(jobId);
		if (text == null) {
			try {
				text = fetcher.fetchText(url);
			}
			catch (PostingFetchException e) {
				mark(jobId, PostingJob.Status.NEEDS_TEXT, e.getMessage());
				return;
			}
			// BR-URL-02: 글자를 거의 못 뽑았으면(로그인·스크립트로 그리는 페이지) 등록하지 않고 공고 글을 받는다
			if (text.strip().length() < MIN_TEXT_CHARS) {
				mark(jobId, PostingJob.Status.NEEDS_TEXT, "페이지에서 공고 글을 찾지 못했어요. 공고 글을 복사해 붙여넣어 주세요.");
				return;
			}
		}
		PostingDraft draft = postings.parse(userId, text);
		if (draft.manualInput()) {
			mark(jobId, PostingJob.Status.NEEDS_INPUT, "회사 이름이나 공고 제목을 찾지 못했어요. 직접 입력해 주세요.");
			return;
		}
		Application created = postings.save(userId,
				new NewPosting(text, draft.companyName(), draft.postingTitle(), url, draft.deadline()));
		db.sql("""
				UPDATE posting_jobs SET status = 'DONE', detail = NULL, application_id = ?, updated_at = now()
				WHERE id = ?""").params(created.id(), jobId).update();
	}

	private String rawText(long jobId) {
		// 링크만 받은 작업은 raw_text가 null이다. single()은 null을 받지 않아 optional()로 읽는다
		return db.sql("SELECT raw_text FROM posting_jobs WHERE id = ?").param(jobId).query(String.class).optional().orElse(null);
	}

	private void mark(long jobId, PostingJob.Status status, String detail) {
		db.sql("UPDATE posting_jobs SET status = ?, detail = ?, updated_at = now() WHERE id = ?")
			.params(status.name(), detail, jobId)
			.update();
	}

}
