package io.github.applylog.posting;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.applylog.text.HtmlText;
import org.springframework.stereotype.Component;

/**
 * 공고 링크의 페이지를 한 번 받아 글자만 뽑는다 (BR-URL-01). 헤드리스 브라우저는 쓰지 않는다.
 * 내부 주소로 가는 링크는 리디렉션까지 따라가며 막는다 (BR-URL-03).
 */
@Component
public class PostingFetcher {

	static final int MAX_BYTES = 2_000_000;

	static final int MAX_REDIRECTS = 3;

	private static final Pattern CHARSET = Pattern.compile("charset=\"?([\\w-]+)", Pattern.CASE_INSENSITIVE);

	private final HttpClient http = HttpClient.newBuilder()
		.followRedirects(HttpClient.Redirect.NEVER) // 넘겨지는 주소도 막아야 해서 직접 따라간다
		.connectTimeout(Duration.ofSeconds(5))
		.build();

	private final Predicate<InetAddress> blocked;

	public PostingFetcher() {
		this(PostingFetcher::internal);
	}

	/** 테스트는 로컬 서버에 붙으려고 막는 기준을 바꾼다. */
	PostingFetcher(Predicate<InetAddress> blocked) {
		this.blocked = blocked;
	}

	/** http·https 주소만 받는다. 아니면 IllegalArgumentException(400). */
	public static URI parse(String url) {
		URI uri;
		try {
			uri = URI.create(url.strip());
		}
		catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("공고 링크 형식이 아니다");
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
			throw new IllegalArgumentException("공고 링크는 http 또는 https 주소여야 한다");
		}
		return uri;
	}

	/** @throws PostingFetchException 읽지 못했다. 메시지는 화면에 그대로 보여 준다 */
	public String fetchText(String url) {
		URI uri = parse(url);
		for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
			guard(uri);
			HttpRequest request = HttpRequest.newBuilder(uri)
				.timeout(Duration.ofSeconds(10))
				.header("User-Agent", "apply-log")
				.header("Accept", "text/html,text/plain")
				.GET()
				.build();
			HttpResponse<InputStream> res;
			try {
				res = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
			}
			catch (IOException e) {
				throw new PostingFetchException("공고 페이지에 연결하지 못했어요.");
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new PostingFetchException("공고 페이지를 읽다 멈췄어요.");
			}
			int code = res.statusCode();
			if (code >= 300 && code < 400) {
				String location = res.headers().firstValue("Location").orElse(null);
				close(res);
				if (location == null) {
					throw new PostingFetchException("공고 페이지가 다른 주소로 넘겼는데 주소가 없어요.");
				}
				uri = parse(uri.resolve(location).toString());
				continue;
			}
			if (code != 200) {
				close(res);
				throw new PostingFetchException("공고 페이지가 " + code + " 응답을 줬어요. 로그인해야 보이는 공고일 수 있어요.");
			}
			String type = res.headers().firstValue("Content-Type").orElse("text/html").toLowerCase(Locale.ROOT);
			if (!type.startsWith("text/") && !type.contains("html")) {
				close(res);
				throw new PostingFetchException("웹 페이지가 아니에요. 공고 글을 붙여넣어 주세요.");
			}
			String body;
			try (InputStream in = res.body()) {
				body = new String(in.readNBytes(MAX_BYTES), charset(type));
			}
			catch (IOException e) {
				throw new PostingFetchException("공고 페이지를 읽다 끊겼어요.");
			}
			return type.contains("html") ? HtmlText.toText(body) : body.strip();
		}
		throw new PostingFetchException("공고 페이지가 다른 주소로 너무 여러 번 넘겼어요.");
	}

	// shortcut: 여기서 확인한 뒤 HttpClient가 이름을 다시 찾는다(DNS 리바인딩은 못 막는다). 여러 사람이 쓰는 서버가 되면 확인한 IP로 바로 붙는다.
	private void guard(URI uri) {
		InetAddress[] all;
		try {
			all = InetAddress.getAllByName(uri.getHost());
		}
		catch (UnknownHostException e) {
			throw new PostingFetchException("공고 링크의 주소를 찾지 못했어요.");
		}
		for (InetAddress address : all) {
			if (blocked.test(address)) {
				throw new PostingFetchException("내부 주소는 읽지 않아요. 공고 글을 붙여넣어 주세요.");
			}
		}
	}

	/** BR-URL-03: 루프백, 사설망, 링크 로컬(클라우드 메타데이터 포함), CGNAT·Tailscale, IPv6 ULA, 멀티캐스트 */
	static boolean internal(InetAddress a) {
		if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
				|| a.isMulticastAddress()) {
			return true;
		}
		byte[] b = a.getAddress();
		if (a instanceof Inet4Address) {
			int first = b[0] & 0xff;
			int second = b[1] & 0xff;
			return first == 0 || (first == 100 && second >= 64 && second <= 127) || first >= 240;
		}
		if (a instanceof Inet6Address) {
			return (b[0] & 0xfe) == 0xfc; // fc00::/7
		}
		return false;
	}

	private static Charset charset(String contentType) {
		Matcher m = CHARSET.matcher(contentType);
		try {
			return m.find() ? Charset.forName(m.group(1)) : StandardCharsets.UTF_8;
		}
		catch (IllegalArgumentException e) {
			return StandardCharsets.UTF_8;
		}
	}

	private static void close(HttpResponse<InputStream> res) {
		try {
			res.body().close();
		}
		catch (IOException e) {
			// 버리는 본문이라 닫기 실패는 무시한다
		}
	}

}
