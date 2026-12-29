package io.quarkusdroneshop.gangi.domain.load;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import org.HdrHistogram.Histogram;

/** 応答時間（マイクロ秒）と件数の集計。 */
public final class Stats {
    private Histogram histogram = new Histogram(3);
    private long requests;
    private long errors;

    public synchronized void add(long nanos, boolean ok) {
        requests++;
        if (!ok) {
            errors++;
        }
        histogram.recordValue(Math.max(1, nanos / 1000));
    }

    /** 集計を取り出して空にする。1件もなければ null。 */
    public synchronized StatsDelta drain() {
        if (requests == 0) {
            return null;
        }
        var buffer = ByteBuffer.allocate(histogram.getNeededByteBufferCapacity());
        int length = histogram.encodeIntoCompressedByteBuffer(buffer);
        var delta = new StatsDelta(Arrays.copyOf(buffer.array(), length), requests, errors);
        histogram.reset();
        requests = 0;
        errors = 0;
        return delta;
    }

    public synchronized void merge(StatsDelta delta) {
        try {
            histogram.add(Histogram.decodeFromCompressedByteBuffer(ByteBuffer.wrap(delta.histogram()), 0));
        } catch (DataFormatException e) {
            throw new IllegalStateException("集計を読めません", e);
        }
        requests += delta.requests();
        errors += delta.errors();
    }

    /** 集計を捨てて、分布が使うメモリを手放す。 */
    public synchronized void release() {
        histogram = new Histogram(1);
        requests = 0;
        errors = 0;
    }

    public synchronized long requests() {
        return requests;
    }

    public synchronized long errors() {
        return errors;
    }

    public synchronized double avgMs() {
        return requests == 0 ? 0 : round(histogram.getMean() / 1000);
    }

    public synchronized double p95Ms() {
        return requests == 0 ? 0 : round(histogram.getValueAtPercentile(95) / 1000.0);
    }

    public synchronized double errorPercent() {
        return requests == 0 ? 0 : round(100.0 * errors / requests);
    }

    public synchronized double percentileMs(double percentile) {
        return requests == 0 ? 0 : round(histogram.getValueAtPercentile(percentile) / 1000.0);
    }

    public synchronized StepStat summary(String name, double seconds) {
        return new StepStat(name, requests, avgMs(), p95Ms(), errorPercent(),
                requests == 0 ? 0 : round(histogram.getMinValue() / 1000.0), percentileMs(50), percentileMs(90),
                percentileMs(99), requests == 0 ? 0 : round(histogram.getMaxValue() / 1000.0),
                seconds <= 0 ? 0 : round(requests / seconds), errors, null);
    }

    public static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
