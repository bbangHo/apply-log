package io.github.applylog.mail;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Service;

/** 메일함에서 읽은 메일을 하나씩 처리한다. 메일마다 따로 커밋해, 한 통이 실패해도 앞서 처리한 메일은 남는다. */
@Service
public class MailSync {

	/**
	 * 동기화 진행 상황 (첫 실행 화면의 "24통 중 12통").
	 * @param total 이번에 읽을 새 메일 수. 메일함이 미리 알려 주지 않으면 null
	 * @param lastError 마지막 동기화가 실패했으면 그 이유
	 */
	public record SyncState(boolean running, int processed, Integer total, OffsetDateTime lastSyncedAt,
			String lastError) {
	}

	private final List<MailSource> sources;

	private final MailProcessor processor;

	// shortcut: 메모리에만 둔다. 앱을 다시 켜면 마지막 동기화 시각이 비었다가 다음 동기화(5분 안)에 채워진다.
	private volatile SyncState state = new SyncState(false, 0, null, null, null);

	/** @param sources 실행 환경은 IMAP 하나, 테스트는 가짜 메일함이 더해진다. */
	public MailSync(List<MailSource> sources, MailProcessor processor) {
		this.sources = sources;
		this.processor = processor;
	}

	// 주기 동기화와 수동 동기화가 겹치면 이어 읽기 위치를 서로 덮어쓰므로 한 번에 하나만 돈다.
	public synchronized void sync(long userId) {
		AtomicInteger processed = new AtomicInteger();
		AtomicInteger total = new AtomicInteger(-1);
		OffsetDateTime last = state.lastSyncedAt();
		state = new SyncState(true, 0, null, last, null);
		try {
			for (MailSource source : sources) {
				source.read(userId, n -> {
					total.set(Math.max(total.get(), 0) + n);
					state = running(processed, total, last);
				}, mail -> {
					processor.process(userId, mail);
					processed.incrementAndGet();
					state = running(processed, total, last);
				});
			}
			state = new SyncState(false, processed.get(), known(total), OffsetDateTime.now(), null);
		}
		catch (RuntimeException e) {
			state = new SyncState(false, processed.get(), known(total), last, e.getMessage());
			throw e;
		}
	}

	/** 동기화 중에도 기다리지 않고 바로 읽는다. */
	public SyncState state() {
		return state;
	}

	/** 실제 메일함(IMAP)의 연결 확인 (BR-SET-01). */
	public MailCheck check() {
		return sources.stream()
			.map(MailSource::check)
			.flatMap(Optional::stream)
			.findFirst()
			.orElse(new MailCheck(false, false, "메일함 설정이 없어요."));
	}

	private static SyncState running(AtomicInteger processed, AtomicInteger total, OffsetDateTime last) {
		return new SyncState(true, processed.get(), known(total), last, null);
	}

	private static Integer known(AtomicInteger total) {
		return total.get() < 0 ? null : total.get();
	}

}
