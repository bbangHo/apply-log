package io.github.applylog.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.Test;

// IMAP 메일 본문 고르기. 메일은 지어낸 것이다.
class MailBodyTest {

	MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));

	MimeBodyPart part(String text, String subtype) throws Exception {
		MimeBodyPart part = new MimeBodyPart();
		part.setText(text, "UTF-8", subtype);
		return part;
	}

	@Test
	void text_plain이_있으면_그것을_쓴다() throws Exception {
		message.setContent(new MimeMultipart("alternative", part("평문 본문", "plain"), part("<p>HTML 본문</p>", "html")));
		message.saveChanges();

		assertThat(ImapMailSource.body(message)).isEqualTo("평문 본문");
	}

	@Test
	void HTML만_있으면_태그를_걷어낸다() throws Exception {
		MimeMultipart related = new MimeMultipart("related",
				part("<html><head><style>p{color:red}</style></head><body><p>가나상사 채용 담당자입니다.</p>"
						+ "<div>서류&nbsp;전형에 <b>합격</b>하셨습니다 &amp; 축하&#46;</div><!-- 숨김 --></body></html>", "html"));
		MimeBodyPart wrapper = new MimeBodyPart();
		wrapper.setContent(related);
		message.setContent(new MimeMultipart("mixed", wrapper));
		message.saveChanges();

		assertThat(ImapMailSource.body(message)).isEqualTo("가나상사 채용 담당자입니다.\n서류 전형에 합격하셨습니다 & 축하.");
	}

	@Test
	void 첨부_파일의_글자는_본문으로_쓰지_않는다() throws Exception {
		MimeBodyPart attachment = part("첨부 내용", "plain");
		attachment.setDisposition(MimeBodyPart.ATTACHMENT);
		message.setContent(new MimeMultipart("mixed", attachment, part("<p>HTML 본문</p>", "html")));
		message.saveChanges();

		assertThat(ImapMailSource.body(message)).isEqualTo("HTML 본문");
	}

	@Test
	void HTML_엔티티는_한_번만_푼다() {
		assertThat(ImapMailSource.htmlToText("&amp;lt;b&amp;gt; &#xAC00;&#9999999;")).isEqualTo("&lt;b&gt; 가");
	}

}
