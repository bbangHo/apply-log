package io.github.applylog.posting;

/** 공고 링크를 읽지 못했다. 메시지는 사용자에게 그대로 보여 준다. */
public class PostingFetchException extends RuntimeException {

	public PostingFetchException(String message) {
		super(message);
	}

}
