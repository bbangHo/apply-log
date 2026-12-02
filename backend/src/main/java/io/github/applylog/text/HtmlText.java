package io.github.applylog.text;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTML에서 글자만 뽑는다. 메일 본문(mail)과 공고 페이지(posting)가 같이 쓴다. */
public final class HtmlText {

	private HtmlText() {
	}

	private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(?:[xX]([0-9a-fA-F]{1,6})|([0-9]{1,7}));");

	// shortcut: 정규식으로 태그만 걷어낸다. 분류·매칭에 쓸 글자만 있으면 된다. 표·인용 구조가 필요해지면 HTML 파서를 들인다.
	public static String toText(String html) {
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
