package io.quarkusdroneshop.gangi.infrastructure.run;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import io.quarkusdroneshop.gangi.domain.load.Segment;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.load.StatsDelta;
import io.quarkusdroneshop.gangi.domain.report.Judge;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;

/**
 * 仮想ユーザーの結果を、区間と全体の集計に入れる。
 * 負荷エージェントでは {@link #drain} で取り出して司令役に送り、司令役は {@link #merge} で足し合わせる。
 */
final class Tally implements LoadGenerator.Results {

    /** 成功したステップを受け取る。 */
    interface Success {
        void accept(Step step, ScenarioClient client, long sent);
    }

    /** ある区間の、前に送ってからの分。 */
    record SegmentDelta(int index, Map<Integer, StatsDelta> steps, long done, long unanswered) {
    }

    /** 前に取り出してからの分。 */
    record Delta(List<SegmentDelta> segments, Map<Integer, StatsDelta> steps, long received, long sent, long pages,
            Map<String, Long> statuses, Map<String, Long> errors, List<Long> runs, List<Long> failures) {
    }

    private final boolean byRamp;
    private final Success success;
    private final List<Segment> segments = new CopyOnWriteArrayList<>();
    private final List<Stats> stepStats = new ArrayList<>();
    private final Stats total = new Stats();
    private volatile Stats interval = new Stats();
    private final LongAdder intervalPages = new LongAdder();
    private final LongAdder intervalReceived = new LongAdder();
    private final LongAdder intervalSent = new LongAdder();
    private final LongAdder totalPages = new LongAdder();
    private final Map<String, Long> statuses = new ConcurrentHashMap<>();
    private final Map<String, Long> errors = new ConcurrentHashMap<>();
    private final AtomicLong[] runs;
    private final AtomicLong[] failures;
    private volatile Segment current;

    /** byRamp は通常テスト（結果を、送った時の区間に数える）。 */
    Tally(int stepCount, int scenarios, boolean byRamp, Success success) {
        this.byRamp = byRamp;
        this.success = success;
        for (int i = 0; i < stepCount; i++) {
            stepStats.add(new Stats());
        }
        this.runs = java.util.stream.Stream.generate(AtomicLong::new).limit(scenarios).toArray(AtomicLong[]::new);
        this.failures = java.util.stream.Stream.generate(AtomicLong::new).limit(scenarios).toArray(AtomicLong[]::new);
    }

    void open(Segment segment) {
        segments.add(segment);
        current = segment;
    }

    Segment current() {
        return current;
    }

    List<Segment> segments() {
        return segments;
    }

    /** その時刻に送ったリクエストが属する区間。 */
    private Segment sentIn(long sent) {
        for (int i = segments.size() - 1; i >= 0; i--) {
            if (sent >= segments.get(i).startNanos()) {
                return segments.get(i);
            }
        }
        return null;
    }

    @Override
    public void completed(int step, long sent, ScenarioClient.Result result) {
        var now = current;
        if (now != null && System.nanoTime() >= now.measureFrom()) {
            now.countDone();
        }
        // 通常テストは、応答が1段より長くかかっても、送った段（送った時の人数）に数える。
        // 限界の測定とスパイクは区間ごとにその場で判定するので、区間内に返った分だけを数える
        var segment = byRamp ? sentIn(sent) : now;
        if (segment != null && sent >= segment.measureFrom()) {
            segment.add(step, result.nanos(), result.ok());
        }
        interval.add(result.nanos(), result.ok());
        intervalReceived.add(result.receivedBytes());
        intervalSent.add(result.sentBytes());
        if (result.page()) {
            intervalPages.increment();
            totalPages.increment();
        }
        stepStats.get(step).add(result.nanos(), result.ok());
        total.add(result.nanos(), result.ok());
        statuses.merge(result.status() == 0 ? "応答なし" : String.valueOf(result.status()), 1L, Long::sum);
    }

    @Override
    public void scenarioEnded(int scenario, boolean failed) {
        runs[scenario].incrementAndGet();
        if (failed) {
            failures[scenario].incrementAndGet();
        }
    }

    @Override
    public void failed(String message) {
        var key = message.length() > 200 ? message.substring(0, 200) : message;
        if (errors.size() < 50 || errors.containsKey(key)) {
            errors.merge(key, 1L, Long::sum);
        }
    }

    @Override
    public void succeeded(Step step, ScenarioClient client, long sent) {
        success.accept(step, client, sent);
    }

    /** 区間の終わりに、目標時間を超えても返らない分を数える（固まった対象を「速い」と判定しないため）。 */
    void addSlowPending(LoadGenerator generator, Judge judge) {
        var segment = current;
        long now = System.nanoTime();
        generator.forEachPending((sent, step) -> {
            if (now - sent > judge.goal(step) * 1e9) {
                segment.add(step, now - sent, true);
            }
        });
    }

    /** 通常テストの停止時に、目標時間を超えても返っていない分を、送った段の遅い応答として数える。 */
    void addUnanswered(LoadGenerator generator, Judge judge) {
        long now = System.nanoTime();
        generator.forEachPending((sent, step) -> {
            var segment = sentIn(sent);
            if (segment != null && sent >= segment.measureFrom() && now - sent > judge.goal(step) * 1e9) {
                segment.add(step, now - sent, true);
                segment.countUnanswered();
            }
        });
    }

    /** 直近の1秒分を取り出して、次の集計を始める。 */
    Stats takeInterval() {
        var stats = interval;
        interval = new Stats();
        return stats;
    }

    long takePages() {
        return intervalPages.sumThenReset();
    }

    long takeReceived() {
        return intervalReceived.sumThenReset();
    }

    long takeSent() {
        return intervalSent.sumThenReset();
    }

    Delta drain() {
        var changed = new ArrayList<SegmentDelta>();
        for (int i = 0; i < segments.size(); i++) {
            var s = segments.get(i);
            var steps = s.drainSteps();
            long done = s.drainDone();
            long unanswered = s.drainUnanswered();
            if (!steps.isEmpty() || done > 0 || unanswered > 0) {
                changed.add(new SegmentDelta(i, steps, done, unanswered));
            }
        }
        var steps = new HashMap<Integer, StatsDelta>();
        for (int i = 0; i < stepStats.size(); i++) {
            var delta = stepStats.get(i).drain();
            if (delta != null) {
                steps.put(i, delta);
            }
        }
        return new Delta(changed, steps, takeReceived(), takeSent(), takePages(), take(statuses), take(errors),
                java.util.Arrays.stream(runs).map(r -> r.getAndSet(0)).toList(),
                java.util.Arrays.stream(failures).map(r -> r.getAndSet(0)).toList());
    }

    private static Map<String, Long> take(Map<String, Long> map) {
        var out = new HashMap<String, Long>();
        for (var key : map.keySet()) {
            var value = map.remove(key);
            if (value != null) {
                out.put(key, value);
            }
        }
        return out;
    }

    void merge(Delta d) {
        for (var s : d.segments()) {
            segments.get(s.index()).merge(s.steps(), s.done(), s.unanswered());
        }
        d.steps().forEach((step, delta) -> {
            stepStats.get(step).merge(delta);
            total.merge(delta);
            interval.merge(delta);
        });
        intervalReceived.add(d.received());
        intervalSent.add(d.sent());
        intervalPages.add(d.pages());
        totalPages.add(d.pages());
        d.statuses().forEach((k, v) -> statuses.merge(k, v, Long::sum));
        d.errors().forEach((k, v) -> errors.merge(k, v, Long::sum));
        for (int i = 0; i < runs.length; i++) {
            runs[i].addAndGet(d.runs().get(i));
            failures[i].addAndGet(d.failures().get(i));
        }
    }

    /** レポートを作った後に呼ぶ。実行中の画面に出す全体の件数とエラーは残す。 */
    void release() {
        segments.forEach(Segment::release);
        stepStats.forEach(Stats::release);
        interval.release();
    }

    Stats total() {
        return total;
    }

    Stats step(int index) {
        return stepStats.get(index);
    }

    long pages() {
        return totalPages.sum();
    }

    Map<String, Long> statuses() {
        return statuses;
    }

    Map<String, Long> errors() {
        return errors;
    }

    long runs(int scenario) {
        return runs[scenario].get();
    }

    long failures(int scenario) {
        return failures[scenario].get();
    }

    long allRuns() {
        return java.util.Arrays.stream(runs).mapToLong(AtomicLong::get).sum();
    }
}
