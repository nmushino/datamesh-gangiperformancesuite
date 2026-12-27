package io.quarkusdroneshop.kaidan;

import org.HdrHistogram.Histogram;

/** 応答時間（マイクロ秒）と件数の集計。 */
final class Stats {
    private final Histogram histogram = new Histogram(3);
    private long requests;
    private long errors;

    synchronized void add(long nanos, boolean ok) {
        requests++;
        if (!ok) {
            errors++;
        }
        histogram.recordValue(Math.max(1, nanos / 1000));
    }

    synchronized long requests() {
        return requests;
    }

    synchronized long errors() {
        return errors;
    }

    synchronized double avgMs() {
        return requests == 0 ? 0 : round(histogram.getMean() / 1000);
    }

    synchronized double p95Ms() {
        return requests == 0 ? 0 : round(histogram.getValueAtPercentile(95) / 1000.0);
    }

    synchronized double errorPercent() {
        return requests == 0 ? 0 : round(100.0 * errors / requests);
    }

    synchronized double percentileMs(double percentile) {
        return requests == 0 ? 0 : round(histogram.getValueAtPercentile(percentile) / 1000.0);
    }

    synchronized Model.StepStat summary(String name, double seconds) {
        return new Model.StepStat(name, requests, avgMs(), p95Ms(), errorPercent(),
                requests == 0 ? 0 : round(histogram.getMinValue() / 1000.0), percentileMs(50), percentileMs(90),
                percentileMs(99), requests == 0 ? 0 : round(histogram.getMaxValue() / 1000.0),
                seconds <= 0 ? 0 : round(requests / seconds), errors, null);
    }

    static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
