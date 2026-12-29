package io.quarkusdroneshop.gangi.domain.load;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** 同じ人数（限界の測定とスパイクは同じ区間）で流している間の集計。 */
public final class Segment {
    private final int users;
    private final long startNanos = System.nanoTime();
    private volatile long endNanos;
    private final Stats stats = new Stats();
    private final AtomicLong done = new AtomicLong();
    private final AtomicLong unanswered = new AtomicLong();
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
        done.incrementAndGet();
    }

    /** テストの終了時にまだ返っていなかった件数。stats には遅い応答として入る。 */
    public void countUnanswered() {
        unanswered.incrementAndGet();
    }

    /** 前に取り出してからの分（ステップ番号ごと）。 */
    public Map<Integer, StatsDelta> drainSteps() {
        var out = new HashMap<Integer, StatsDelta>();
        byStep.forEach((step, s) -> {
            var delta = s.drain();
            if (delta != null) {
                out.put(step, delta);
            }
        });
        return out;
    }

    public long drainDone() {
        return done.getAndSet(0);
    }

    public long drainUnanswered() {
        return unanswered.getAndSet(0);
    }

    /** 他で集めた分を足す。 */
    public void merge(Map<Integer, StatsDelta> steps, long doneCount, long unansweredCount) {
        steps.forEach((step, delta) -> {
            stats.merge(delta);
            byStep.computeIfAbsent(step, k -> new Stats()).merge(delta);
        });
        done.addAndGet(doneCount);
        unanswered.addAndGet(unansweredCount);
    }

    /** レポートを作った後に、応答時間の分布を手放す。区間の数と種類は残る。 */
    public void release() {
        stats.release();
        byStep.clear();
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
        return done.get();
    }

    public long unanswered() {
        return unanswered.get();
    }

    public String phase() {
        return phase;
    }

    public boolean measured() {
        return measured;
    }
}
