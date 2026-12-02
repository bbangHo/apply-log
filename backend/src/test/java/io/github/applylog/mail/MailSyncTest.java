package io.github.applylog.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.Test;

// 동기화 진행 상황(첫 실행 화면의 "24통 중 12통"). DB 없이 가짜 메일함과 가짜 처리기로 본다.
class MailSyncTest {

	static final Mail MAIL = new Mail("<a@x>", "hr@example.com", null, "제목", "본문", OffsetDateTime.now());

	MailProcessor processor = mock(MailProcessor.class);

	/** 새 메일 2통을 알리고 넘기는 메일함 */
	MailSource twoMails = new MailSource() {
		@Override
		public void read(long userId, Consumer<Mail> handler) {
			read(userId, n -> {
			}, handler);
		}

		@Override
		public void read(long userId, IntConsumer onTotal, Consumer<Mail> handler) {
			onTotal.accept(2);
			handler.accept(MAIL);
			handler.accept(MAIL);
		}
	};

	@Test
	void 읽는_동안_진행_상황을_바로_보여_준다() {
		List<MailSync.SyncState> seen = new ArrayList<>();
		MailSync sync = new MailSync(List.of(twoMails), processor);
		doAnswer(inv -> {
			seen.add(sync.state());
			return null;
		}).when(processor).process(anyLong(), any());

		sync.sync(1);

		assertThat(seen).allSatisfy(s -> assertThat(s.running()).isTrue());
		assertThat(seen).extracting(MailSync.SyncState::processed).containsExactly(0, 1);
		assertThat(seen).extracting(MailSync.SyncState::total).containsOnly(2);
		MailSync.SyncState done = sync.state();
		assertThat(done.running()).isFalse();
		assertThat(done.processed()).isEqualTo(2);
		assertThat(done.lastSyncedAt()).isNotNull();
		assertThat(done.lastError()).isNull();
	}

	@Test
	void 실패하면_이유를_남기고_마지막_동기화_시각은_그대로() {
		MailSync sync = new MailSync(List.of(twoMails), processor);
		sync.sync(1);
		OffsetDateTime last = sync.state().lastSyncedAt();
		doThrow(new IllegalStateException("IMAP 읽기 실패")).when(processor).process(anyLong(), any());

		assertThatThrownBy(() -> sync.sync(1)).isInstanceOf(IllegalStateException.class);

		assertThat(sync.state().running()).isFalse();
		assertThat(sync.state().lastError()).isEqualTo("IMAP 읽기 실패");
		assertThat(sync.state().lastSyncedAt()).isEqualTo(last);
	}

	@Test // BR-SET-01
	void 실제_메일함이_없으면_설정이_없다고_알린다() {
		MailCheck check = new MailSync(List.of(twoMails), processor).check();

		assertThat(check.configured()).isFalse();
		assertThat(check.ok()).isFalse();
	}

}
