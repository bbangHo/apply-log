package io.github.applylog.posting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// 공고 링크 읽기 (BR-URL-01·03). 가짜 공고 사이트(JDK HttpServer)를 127.0.0.1에 띄운다.
class PostingFetcherTest {

	HttpServer server;

	String base;

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/job", ex -> reply(ex, 200, "text/html; charset=UTF-8",
				"<html><head><script>var x=1;</script></head><body><h1>[가나소프트] 백엔드 개발자</h1><p>마감 12월 10일</p></body></html>"));
		server.createContext("/gone", ex -> reply(ex, 404, "text/html", "없음"));
		server.createContext("/pdf", ex -> reply(ex, 200, "application/pdf", "%PDF"));
		server.createContext("/to-internal", ex -> {
			ex.getResponseHeaders().add("Location", "http://127.0.0.2:" + server.getAddress().getPort() + "/job");
			reply(ex, 302, "text/html", "");
		});
		server.start();
		base = "http://127.0.0.1:" + server.getAddress().getPort();
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	static void reply(HttpExchange ex, int status, String type, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		ex.getResponseHeaders().add("Content-Type", type);
		ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) {
			ex.getResponseBody().write(bytes);
		}
		ex.close();
	}

	/** 로컬 가짜 사이트에는 붙되, 127.0.0.2는 내부 주소로 막는 fetcher */
	PostingFetcher allowingLocal() {
		return new PostingFetcher(a -> a.getHostAddress().equals("127.0.0.2"));
	}

	@Test // BR-URL-01
	void 페이지에서_글자만_뽑는다() {
		String text = allowingLocal().fetchText(base + "/job");

		assertThat(text).contains("[가나소프트] 백엔드 개발자", "마감 12월 10일").doesNotContain("var x", "<h1>");
	}

	@Test // BR-URL-03
	void 내부_주소는_읽지_않는다() {
		assertThatThrownBy(() -> new PostingFetcher().fetchText(base + "/job"))
			.isInstanceOf(PostingFetchException.class)
			.hasMessageContaining("내부 주소");
	}

	@Test // BR-URL-03
	void 내부_주소로_넘기는_리디렉션도_막는다() {
		assertThatThrownBy(() -> allowingLocal().fetchText(base + "/to-internal"))
			.isInstanceOf(PostingFetchException.class)
			.hasMessageContaining("내부 주소");
	}

	@Test
	void 오류_응답이나_웹_페이지가_아니면_읽지_못한다() {
		assertThatThrownBy(() -> allowingLocal().fetchText(base + "/gone")).hasMessageContaining("404");
		assertThatThrownBy(() -> allowingLocal().fetchText(base + "/pdf")).hasMessageContaining("웹 페이지가 아니");
	}

	@ParameterizedTest // BR-URL-03
	@ValueSource(strings = { "127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.0.10", "169.254.169.254", "100.81.67.108",
			"0.0.0.0", "224.0.0.1", "::1", "fe80::1", "fd12::1" })
	void 내부_주소(String ip) throws IOException {
		assertThat(PostingFetcher.internal(InetAddress.getByName(ip))).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "8.8.8.8", "203.0.113.7", "100.63.255.255", "100.128.0.1", "2001:4860:4860::8888" })
	void 바깥_주소(String ip) throws IOException {
		assertThat(PostingFetcher.internal(InetAddress.getByName(ip))).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "ftp://example.com/a", "file:///etc/passwd", "javascript:alert(1)", "example.com/job",
			"http://" })
	void http_https가_아니면_400(String url) {
		assertThatThrownBy(() -> PostingFetcher.parse(url)).isInstanceOf(IllegalArgumentException.class);
	}

}
