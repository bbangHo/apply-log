package io.github.applylog.progress;

/** 결과. 진행중이 아니면 종료된 지원이다. */
public enum Outcome {
	IN_PROGRESS, PASSED, FAILED, WITHDRAWN;

	public boolean closed() {
		return this != IN_PROGRESS;
	}
}
