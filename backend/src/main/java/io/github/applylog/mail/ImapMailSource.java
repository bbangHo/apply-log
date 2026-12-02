package io.github.applylog.mail;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import io.github.applylog.text.HtmlText;
import jakarta.mail.Address;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Gmail 채용 라벨을 IMAP으로 읽는다 (ADR 0001). Gmail 라벨은 IMAP 폴더 이름으로 보인다.
 * 이어 읽기 위치(UIDVALIDITY, 마지막 UID)는 mail_sync_state에 둔다 (BR-MAIL-08).
 * 주소·앱 비밀번호·라벨 중 하나라도 비어 있으면 아무것도 읽지 않는다.
 */
@Component
class ImapMailSource implements MailSource {

	private static final Logger log = LoggerFactory.getLogger(ImapMailSource.class);

	private final JdbcClient db;

	private final String protocol;

	private final String host;

	private final int port;

	private final String address;

	private final String password;

	private final String label;

	@Autowired
	ImapMailSource(JdbcClient db, @Value("${applylog.gmail.address}") String address,
			@Value("${applylog.gmail.app-password}") String password, @Value("${applylog.gmail.label}") String label) {
		this(db, "imaps", "imap.gmail.com", 993, address, password, label);
		log.info(enabled() ? "Gmail IMAP을 켠다. 라벨: {}" : "Gmail 설정이 비어 있어 IMAP을 읽지 않는다", label);
	}

	/** 테스트는 평문 IMAP 서버(GreenMail)를 쓴다. */
	ImapMailSource(JdbcClient db, String protocol, String host, int port, String address, String password,
			String label) {
		this.db = db;
		this.protocol = protocol;
		this.host = host;
		this.port = port;
		this.address = address;
		this.password = password;
		this.label = label;
	}

	boolean enabled() {
		return !address.isBlank() && !password.isBlank() && !label.isBlank();
	}

	@Override
	public void read(long userId, Consumer<Mail> handler) {
		read(userId, n -> {
		}, handler);
	}

	@Override
	public void read(long userId, IntConsumer onTotal, Consumer<Mail> handler) {
		if (!enabled()) {
			return;
		}
		try (Store store = Session.getInstance(new Properties()).getStore(protocol)) {
			store.connect(host, port, address, password);
			// BR-MAIL-01: 채용 라벨 폴더만 연다. 읽기 전용이라 읽음 표시도 바꾸지 않는다.
			Folder folder = store.getFolder(label);
			folder.open(Folder.READ_ONLY);
			try (folder) {
				readNew(userId, (UIDFolder) folder, onTotal, handler);
			}
		}
		catch (MessagingException e) {
			throw new IllegalStateException("IMAP 읽기 실패: " + e.getMessage(), e);
		}
	}

	/** BR-SET-01: 실패하면 고칠 .env 항목 이름을 넣어 알려 준다. */
	@Override
	public Optional<MailCheck> check() {
		if (!enabled()) {
			return Optional.of(new MailCheck(false, false,
					".env의 GMAIL_ADDRESS, GMAIL_APP_PASSWORD, GMAIL_LABEL 중 비어 있는 값이 있어요."));
		}
		try (Store store = Session.getInstance(new Properties()).getStore(protocol)) {
			store.connect(host, port, address, password);
			Folder folder = store.getFolder(label);
			if (!folder.exists()) {
				return Optional.of(new MailCheck(true, false,
						"Gmail에 '" + label + "' 라벨이 없어요. .env의 GMAIL_LABEL을 확인하세요."));
			}
			return Optional.of(new MailCheck(true, true, "'" + label + "' 라벨 연결됨 · 메일 " + folder.getMessageCount() + "통"));
		}
		catch (AuthenticationFailedException e) {
			return Optional.of(new MailCheck(true, false,
					"Gmail 로그인에 실패했어요. .env의 GMAIL_ADDRESS와 GMAIL_APP_PASSWORD(앱 비밀번호 16자리)를 확인하세요."));
		}
		catch (MessagingException e) {
			return Optional.of(new MailCheck(true, false, "Gmail에 연결하지 못했어요. 인터넷 연결을 확인하세요."));
		}
	}

	private void readNew(long userId, UIDFolder folder, IntConsumer onTotal, Consumer<Mail> handler)
			throws MessagingException {
		long validity = folder.getUIDValidity();
		// BR-MAIL-08: UIDVALIDITY가 바뀌었으면 처음부터. 다시 읽은 메일은 BR-MAIL-06이 거른다.
		long from = position(userId).filter(p -> p[0] == validity).map(p -> p[1] + 1).orElse(1L);
		int count = 0;
		Message[] messages = folder.getMessagesByUID(from, UIDFolder.LASTUID);
		boolean onlyOld = messages.length == 1 && folder.getUID(messages[0]) < from;
		onTotal.accept(onlyOld ? 0 : messages.length);
		for (Message message : messages) {
			long uid = folder.getUID(message);
			if (uid < from) {
				continue; // "n:*"는 새 메일이 없어도 마지막 메일 하나를 돌려준다
			}
			handler.accept(toMail(message, validity, uid));
			save(userId, validity, uid); // 처리가 끝난 메일까지만 앞당긴다. 실패하면 위 줄에서 예외로 멈춘다.
			count++;
		}
		log.info("IMAP 라벨 {}에서 새 메일 {}통 처리", label, count);
	}

	/** {uidValidity, lastUid} */
	private Optional<long[]> position(long userId) {
		return db.sql("SELECT uid_validity, last_uid FROM mail_sync_state WHERE user_id = ?")
			.param(userId)
			.query((rs, i) -> new long[] { rs.getLong(1), rs.getLong(2) })
			.optional();
	}

	private void save(long userId, long validity, long uid) {
		db.sql("""
				INSERT INTO mail_sync_state (user_id, uid_validity, last_uid) VALUES (?, ?, ?)
				ON CONFLICT (user_id) DO UPDATE SET uid_validity = EXCLUDED.uid_validity, last_uid = EXCLUDED.last_uid""")
			.params(userId, validity, uid)
			.update();
	}

	private static Mail toMail(Message message, long validity, long uid) throws MessagingException {
		String messageId = ((MimeMessage) message).getMessageID();
		if (messageId == null) {
			// Message-ID가 없는 메일도 처리는 한다. UIDVALIDITY가 바뀌면 다시 처리될 수 있다.
			messageId = "<imap-" + validity + "-" + uid + "@applylog>";
		}
		Address[] from = message.getFrom();
		InternetAddress sender = from != null && from.length > 0 && from[0] instanceof InternetAddress a ? a : null;
		Date date = message.getReceivedDate() != null ? message.getReceivedDate() : message.getSentDate();
		OffsetDateTime receivedAt = date == null ? OffsetDateTime.now()
				: OffsetDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault());
		try {
			return new Mail(messageId, sender == null ? null : sender.getAddress(),
					sender == null ? null : sender.getPersonal(), message.getSubject(), body(message), receivedAt);
		}
		catch (IOException e) {
			throw new MessagingException("본문 읽기 실패", e);
		}
	}

	/** text/plain을 먼저 쓰고, 없으면 HTML에서 태그를 걷어낸다. 첨부 파일은 보지 않는다. */
	static String body(Part part) throws MessagingException, IOException {
		String plain = find(part, "text/plain");
		if (plain != null) {
			return plain;
		}
		String html = find(part, "text/html");
		return html == null ? "" : htmlToText(html);
	}

	private static String find(Part part, String type) throws MessagingException, IOException {
		if (Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
			return null;
		}
		if (part.isMimeType(type)) {
			return part.getContent().toString();
		}
		if (part.isMimeType("multipart/*")) {
			Multipart multipart = (Multipart) part.getContent();
			for (int i = 0; i < multipart.getCount(); i++) {
				String found = find(multipart.getBodyPart(i), type);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}

	static String htmlToText(String html) {
		return HtmlText.toText(html);
	}

}
