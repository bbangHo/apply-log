package io.github.applylog.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Properties;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetupTest;
import io.github.applylog.llm.LlmClient;
import io.github.applylog.llm.LlmService;
import io.github.applylog.progress.ApplicationService;
import io.github.applylog.progress.TestDb;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// 테스트용 IMAP 서버(GreenMail)에 지어낸 메일을 넣고 읽는다. 근거: docs/규칙.md (줄 번호는 각 테스트에)
class ImapMailSourceTest {

	static final String ADDRESS = "me@example.com";

	static final String PASSWORD = "test-password";

	static final String LABEL = "채용";

	GreenMail server;

	Session session = Session.getInstance(new Properties());

	long user;

	ImapMailSource source;

	@BeforeAll
	static void docker() {
		assumeTrue(TestDb.dockerAvailable(), "Docker가 없어 DB 테스트를 건너뛴다");
	}

	@BeforeEach
	void setUp() throws MessagingException {
		server = new GreenMail(ServerSetupTest.IMAP.dynamicPort());
		server.start();
		server.setUser(ADDRESS, ADDRESS, PASSWORD);
		user = TestDb.newUser();
		source = source(ADDRESS);
		try (Store store = connect()) {
			store.getFolder(LABEL).create(Folder.HOLDS_MESSAGES);
		}
	}

	@AfterEach
	void tearDown() {
		server.stop();
	}

	ImapMailSource source(String address) {
		return new ImapMailSource(TestDb.jdbc(), "imap", "localhost", server.getImap().getPort(), address, PASSWORD,
				LABEL);
	}

	Store connect() throws MessagingException {
		Store store = session.getStore("imap");
		store.connect("localhost", server.getImap().getPort(), ADDRESS, PASSWORD);
		return store;
	}

	/** 지어낸 메일을 폴더(라벨)에 넣는다. */
	void put(String folderName, String subject, String body) throws Exception {
		MimeMessage m = new MimeMessage(session);
		m.setFrom(new InternetAddress("hr@example.com", "가나상사 채용팀", "UTF-8"));
		m.setSubject(subject, "UTF-8");
		m.setText(body, "UTF-8");
		m.setSentDate(new Date());
		m.saveChanges(); // Message-ID를 만든다
		try (Store store = connect()) {
			store.getFolder(folderName).appendMessages(new Message[] { m });
		}
	}

	List<String> readSubjects() {
		List<String> subjects = new ArrayList<>();
		source.read(user, mail -> subjects.add(mail.subject()));
		return subjects;
	}

	// BR-MAIL-08 (docs/규칙.md:71): 마지막 UID 이후만 읽는다
	@Test
	void BR_MAIL_08_이어_읽기_마지막_UID_이후만_읽는다() throws Exception {
		put(LABEL, "첫 메일", "본문");
		put(LABEL, "둘째 메일", "본문");
		assertThat(readSubjects()).containsExactly("첫 메일", "둘째 메일");

		put(LABEL, "셋째 메일", "본문");

		assertThat(readSubjects()).containsExactly("셋째 메일");
		assertThat(readSubjects()).isEmpty();
	}

	// BR-MAIL-08 (docs/규칙.md:71), BR-MAIL-06 (docs/규칙.md:69): UIDVALIDITY가 바뀌면 처음부터 읽고, 같은 메일은 다시 기록하지 않는다
	@Test
	void BR_MAIL_08_UIDVALIDITY가_바뀌면_처음부터_읽고_중복은_BR_MAIL_06이_막는다() throws Exception {
		MailProcessor processor = new MailProcessor(TestDb.jdbc(), new ApplicationService(TestDb.jdbc()),
				new LlmMailClassifier(new LlmService(org.mockito.Mockito.mock(LlmClient.class), TestDb.jdbc())), 200);
		put(LABEL, "가나상사 서류 전형 결과", "서류 전형에 합격하셨습니다.");
		put(LABEL, "(광고) 채용 소식", "뉴스레터");
		source.read(user, mail -> processor.process(user, mail));
		// 서버에서 폴더가 다시 만들어진 것과 같다
		TestDb.jdbc().sql("UPDATE mail_sync_state SET uid_validity = uid_validity + 1 WHERE user_id = ?")
			.param(user).update();

		assertThat(readSubjects()).hasSize(2);
		source.read(user, mail -> processor.process(user, mail));
		source.read(user, mail -> processor.process(user, mail));

		assertThat(mailEvents()).isEqualTo(2);
	}

	// BR-MAIL-01 (docs/규칙.md:64): 채용 라벨 밖(받은편지함) 메일은 읽지 않는다
	@Test
	void BR_MAIL_01_라벨_밖_메일은_읽지_않는다() throws Exception {
		put("INBOX", "받은편지함 메일", "본문");
		put(LABEL, "라벨 메일", "본문");

		assertThat(readSubjects()).containsExactly("라벨 메일");
	}

	@Test
	void 처리에_실패한_메일은_위치를_앞당기지_않아_다음에_다시_읽는다() throws Exception {
		put(LABEL, "첫 메일", "본문");
		put(LABEL, "실패할 메일", "본문");
		put(LABEL, "셋째 메일", "본문");

		assertThatThrownBy(() -> source.read(user, mail -> {
			if (mail.subject().equals("실패할 메일")) {
				throw new IllegalStateException("처리 실패");
			}
		})).hasMessage("처리 실패");

		assertThat(readSubjects()).containsExactly("실패할 메일", "셋째 메일");
	}

	@Test
	void Gmail_설정이_비어_있으면_연결하지_않는다() {
		ImapMailSource blank = source("");
		server.stop(); // 연결하려 하면 실패한다

		List<Mail> read = new ArrayList<>();
		blank.read(user, read::add);

		assertThat(read).isEmpty();
	}

	@Test
	void 메일_헤더를_옮긴다() throws Exception {
		put(LABEL, "제목입니다", "본문입니다");

		List<Mail> read = new ArrayList<>();
		source.read(user, read::add);

		Mail mail = read.get(0);
		assertThat(mail.messageId()).isNotBlank();
		assertThat(mail.fromAddress()).isEqualTo("hr@example.com");
		assertThat(mail.fromName()).isEqualTo("가나상사 채용팀");
		assertThat(mail.body()).isEqualTo("본문입니다");
	}

	@Test
	void 읽기_전에_새_메일_수를_알린다() throws Exception {
		put(LABEL, "하나", "본문");
		put(LABEL, "둘", "본문");
		List<Integer> totals = new ArrayList<>();

		source.read(user, totals::add, mail -> {
		});
		source.read(user, totals::add, mail -> {
		});

		assertThat(totals).containsExactly(2, 0); // 두 번째는 새 메일이 없다
	}

	@Test // BR-SET-01
	void 연결_확인_성공이면_라벨과_메일_수() throws Exception {
		put(LABEL, "하나", "본문");

		assertThat(source.check()).hasValueSatisfying(c -> {
			assertThat(c.ok()).isTrue();
			assertThat(c.detail()).contains("채용", "1통");
		});
	}

	@Test // BR-SET-01
	void 연결_확인_실패는_고칠_env_항목을_알린다() {
		ImapMailSource wrongPassword = new ImapMailSource(TestDb.jdbc(), "imap", "localhost",
				server.getImap().getPort(), ADDRESS, "틀린-비밀번호", LABEL);
		ImapMailSource noLabel = new ImapMailSource(TestDb.jdbc(), "imap", "localhost", server.getImap().getPort(),
				ADDRESS, PASSWORD, "없는라벨");

		assertThat(wrongPassword.check()).hasValueSatisfying(c -> {
			assertThat(c.ok()).isFalse();
			assertThat(c.detail()).contains("GMAIL_APP_PASSWORD");
		});
		assertThat(noLabel.check()).hasValueSatisfying(c -> assertThat(c.detail()).contains("GMAIL_LABEL"));
		assertThat(source("").check()).hasValueSatisfying(c -> {
			assertThat(c.configured()).isFalse();
			assertThat(c.detail()).contains("GMAIL_ADDRESS");
		});
	}

	long mailEvents() {
		return TestDb.jdbc().sql("SELECT count(*) FROM mail_events WHERE user_id = ?").param(user)
			.query(Long.class).single();
	}

}
