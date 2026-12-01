package io.github.applylog.mail;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.mail.Address;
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
		if (!enabled()) {
			return;
		}
		try (Store store = Session.getInstance(new Properties()).getStore(protocol)) {
			store.connect(host, port, address, password);
			// BR-MAIL-01: 채용 라벨 폴더만 연다. 읽기 전용이라 읽음 표시도 바꾸지 않는다.
			Folder folder = store.getFolder(label);
			folder.open(Folder.READ_ONLY);
			try (folder) {
				readNew(userId, (UIDFolder) folder, handler);
			}
		}
		catch (MessagingException e) {
			throw new IllegalStateException("IMAP 읽기 실패: " + e.getMessage(), e);
		}
	}

	private void readNew(long userId, UIDFolder folder, Consumer<Mail> handler) throws MessagingException {
		long validity = folder.getUIDValidity();
		// BR-MAIL-08: UIDVALIDITY가 바뀌었으면 처음부터. 다시 읽은 메일은 BR-MAIL-06이 거른다.
		long from = position(userId).filter(p -> p[0] == validity).map(p -> p[1] + 1).orElse(1L);
		int count = 0;
		for (Message message : folder.getMessagesByUID(from, UIDFolder.LASTUID)) {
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

	private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(?:[xX]([0-9a-fA-F]{1,6})|([0-9]{1,7}));");

	// shortcut: 정규식으로 태그만 걷어낸다. 분류·매칭에 쓸 글자만 있으면 된다. 표·인용 구조가 필요해지면 HTML 파서를 들인다.
	static String htmlToText(String html) {
		String text = html.replaceAll("(?is)<(style|script|head)\\b.*?</\\1\\s*>", " ")
			.replaceAll("(?is)<!--.*?-->", " ")
			.replaceAll("(?i)<br\\s*/?>|</(p|div|tr|li|h[1-6])\\s*>", "\n")
			.replaceAll("(?i)</t[dh]\\s*>", " ")
			.replaceAll("(?s)<[^>]*>", "") // <b> 같은 글자 꾸밈 태그가 낱말을 끊지 않게 빈 문자열로
			.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
			.replace("&#39;", "'");
		Matcher m = NUMERIC_ENTITY.matcher(text);
		StringBuilder out = new StringBuilder();
		while (m.find()) {
			int code = m.group(1) != null ? Integer.parseInt(m.group(1), 16) : Integer.parseInt(m.group(2));
			String ch = Character.isValidCodePoint(code) ? Character.toString(code) : " ";
			m.appendReplacement(out, Matcher.quoteReplacement(ch));
		}
		m.appendTail(out);
		return out.toString().replace("&amp;", "&") // 마지막에 바꿔야 "&amp;lt;"가 "<"로 두 번 풀리지 않는다
			.replaceAll("[ \\t\\x0B\\f\\r]+", " ")
			.replaceAll(" *\\n[ \\n]*", "\n")
			.strip();
	}

}
