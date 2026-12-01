package io.github.applylog.progress;

/** 자동 반영 지표 (#15). 정의는 MetricsService 한 곳에 둔다. */
public record Metrics(Ratio autoApplyRate, Ratio classificationAccuracy) {

	/** @param rate numerator / denominator. 분모가 0이면 null */
	public record Ratio(long numerator, long denominator, Double rate) {

		static Ratio of(long numerator, long denominator) {
			return new Ratio(numerator, denominator, denominator == 0 ? null : (double) numerator / denominator);
		}

	}

}
