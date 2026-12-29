package io.quarkusdroneshop.gangi.domain.load;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** 同じ人数（限界の測定とスパイクは同じ区間）で流している間の集計。 */
public final class Segment {
    private final int users;
    private final long startNanos = System.nanoTime();
    private volatile long endNanos;
    private final Stats stats = new Stats();
    private final LongAdder done = new LongAdder();
    private final LongAdder unanswered = new LongAdder();
    private final Map<Integer, Stats> byStep = new ConcurrentHashMap<>();
    private final String phase;
    private final long measureFrom;
    private final boolean measured;

    /** phase が null は通常テスト。measured が false の区間は判定に使わない。 */
    public Segment(int users, String phase, int warmupSeconds, boolean measured) {
        this.users = users;
        this.phase = phase;
        this.measureFrom = startNanos + warmupSeconds * 1_000_000_000L;
        this.measured = measured;
    }

    public void add(int step, long nanos, boolean ok) {
        stats.add(nanos, ok);
        byStep.computeIfAbsent(step, k -> new Stats()).add(nanos, ok);
    }

    /** この区間の間に返ってきた件数。通常テストの件/秒はこれで出す（stats は送った段に数えるため）。 */
    public void countDone() {
        done.increment();
    }

    /** テストの終了時にまだ返っていなかった件数。stats には遅い応答として入る。 */
    public void countUnanswered() {
        unanswered.increment();
    }

    public void close() {
        if (endNanos == 0) {
            endNanos = System.nanoTime();
        }
    }

    public int users() {
        return users;
    }

    public long startNanos() {
        return startNanos;
    }

    /** これより前に送ったリクエストは判定に入れない（人数を増やした直後の慣らし）。 */
    public long measureFrom() {
        return measureFrom;
    }

    /** 終わっていなければ今。 */
    public long endOrNow() {
        return endNanos == 0 ? System.nanoTime() : endNanos;
    }

    public double seconds() {
        return Math.max(0, endOrNow() - measureFrom) / 1e9;
    }

    public Stats stats() {
        return stats;
    }

    public Map<Integer, Stats> byStep() {
        return byStep;
    }

    public long done() {
        return done.sum();
    }

    public long unanswered() {
        return unanswered.sum();
    }

    public String phase() {
        return phase;
    }

    public boolean measured() {
        return measured;
    }
}
