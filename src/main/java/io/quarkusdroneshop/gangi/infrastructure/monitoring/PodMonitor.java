package io.quarkusdroneshop.gangi.infrastructure.monitoring;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntSupplier;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.domain.monitoring.QuarkusMetrics;

/** テスト中に、登録した対象を一定間隔で記録する。取得に失敗してもテストは止めない。 */
public final class PodMonitor {
    private static final class Series {
        final Monitoring.Target target;
        final List<Monitoring.Sample> samples = new CopyOnWriteArrayList<>();
        final Map<String, int[]> restarts = new java.util.concurrent.ConcurrentHashMap<>();
        /** 直近の指標。累計の値は差から求める。 */
        final Map<String, Deque<QuarkusMetrics.Reading>> readings = new HashMap<>();
        volatile String error;

        Series(Monitoring.Target target) {
            this.target = target;
        }
    }

    /**
     * GC の割合を測る長さ。停止時間は停止が終わったときにまとめて加わるので、
     * 読む間隔（0.5秒）でそのまま割ると 100% を超えることがある。
     */
    private static final long GC_WINDOW_NANOS = 2_000_000_000L;

    private final KubeClient kube;
    private final List<Series> series;
    private final int intervalMillis;
    private Thread thread;
    private boolean first = true;

    public PodMonitor(KubeClient kube, List<Monitoring.Target> targets, int intervalMillis) {
        this.kube = kube;
        this.series = targets.stream().map(Series::new).toList();
        this.intervalMillis = Math.max(100, intervalMillis);
    }

    public void start(IntSupplier users) {
        if (series.isEmpty()) {
            return;
        }
        long started = System.nanoTime();
        thread = Thread.ofVirtual().name("gangi-monitor").start(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    long from = System.nanoTime();
                    // 秒は 0.1 秒の単位で記録する
                    poll(Math.round((from - started) / 1e8) / 10.0, users.getAsInt());
                    // 取得にかかった時間を引いて、間隔がずれていかないようにする
                    Thread.sleep(Math.max(0, intervalMillis - (System.nanoTime() - from) / 1_000_000L));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    public void stop() throws InterruptedException {
        if (thread != null) {
            thread.interrupt();
            thread.join(5000);
        }
    }

    private void poll(double second, int users) throws InterruptedException {
        for (var s : series) {
            try {
                var pods = kube.pods(s.target);
                s.samples.add(sample(second, users, pods, s.readings));
                for (var p : pods) {
                    // 開始後に現れた Pod の再起動は 0 からの増分として数える
                    var seen = s.restarts.computeIfAbsent(p.name(),
                            n -> new int[] { first ? p.restarts() : 0, p.restarts() });
                    seen[1] = p.restarts();
                }
                s.error = pods.isEmpty() ? "Pod がありません"
                        : pods.stream().map(Monitoring.Pod::jvmError).filter(e -> e != null).findFirst().orElse(null);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                s.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }
        first = false;
    }

    public static Monitoring.Sample sample(double second, int users, List<Monitoring.Pod> pods,
            Map<String, Deque<QuarkusMetrics.Reading>> history) {
        var cpu = new ArrayList<Double>();
        var memory = new ArrayList<Double>();
        double cpuMilli = 0;
        double memoryMiB = 0;
        for (var p : pods) {
            if (p.cpuMilli() != null) {
                cpuMilli += p.cpuMilli();
                if (p.cpuLimitMilli() != null && p.cpuLimitMilli() > 0) {
                    cpu.add(100 * p.cpuMilli() / p.cpuLimitMilli());
                }
            }
            if (p.memoryMiB() != null) {
                memoryMiB += p.memoryMiB();
                if (p.memoryLimitMiB() != null && p.memoryLimitMiB() > 0) {
                    memory.add(100 * p.memoryMiB() / p.memoryLimitMiB());
                }
            }
        }
        // Quarkus の指標。ヒープは合計、割合とスレッド数は一番高い Pod
        var heapPercent = new ArrayList<Double>();
        var gcPercent = new ArrayList<Double>();
        var threads = new ArrayList<Double>();
        Double heapMiB = null;
        double requests = 0;
        double requestSeconds = 0;
        double rps = 0;
        boolean served = false;
        Double dbActive = null;
        Double dbAwaiting = null;
        double dbAcquired = 0;
        double dbWait = 0;
        for (var p : pods) {
            var now = p.jvm();
            if (now == null) {
                continue;
            }
            var readings = history.computeIfAbsent(p.name(), n -> new ArrayDeque<>());
            var before = readings.peekLast();
            // 累計が減ったときは再起動したので、前の値は使わない
            if (before != null && now.gcSeconds() != null && before.gcSeconds() != null
                    && now.gcSeconds() < before.gcSeconds()) {
                readings.clear();
                before = null;
            }
            readings.addLast(now);
            // 先頭は、2秒以上前の中で一番新しい値にする
            while (readings.size() > 2) {
                var oldest = readings.removeFirst();
                if (now.atNanos() - readings.getFirst().atNanos() < GC_WINDOW_NANOS) {
                    readings.addFirst(oldest);
                    break;
                }
            }
            var from = readings.getFirst();
            double span = now.atNanos() - from.atNanos();
            if (now.gcSeconds() != null && span >= GC_WINDOW_NANOS) {
                double spent = now.gcSeconds() - (from.gcSeconds() == null ? 0 : from.gcSeconds());
                gcPercent.add(Math.min(100, 100 * spent / (span / 1e9)));
            }
            if (now.heapMiB() != null) {
                heapMiB = (heapMiB == null ? 0 : heapMiB) + now.heapMiB();
                if (now.heapMaxMiB() != null && now.heapMaxMiB() > 0) {
                    heapPercent.add(100 * now.heapMiB() / now.heapMaxMiB());
                }
            }
            if (now.threads() != null) {
                threads.add(now.threads());
            }
            if (now.dbActive() != null) {
                dbActive = (dbActive == null ? 0 : dbActive) + now.dbActive();
            }
            if (now.dbAwaiting() != null) {
                dbAwaiting = (dbAwaiting == null ? 0 : dbAwaiting) + now.dbAwaiting();
            }
            // 前回からの増分で、接続1回あたりの取得時間を出す。再起動で累計が減ったときは使わない
            if (before != null && now.dbAcquired() != null && before.dbAcquired() != null && now.dbWaitMs() != null
                    && before.dbWaitMs() != null && now.dbAcquired() > before.dbAcquired()
                    && now.dbWaitMs() >= before.dbWaitMs()) {
                dbAcquired += now.dbAcquired() - before.dbAcquired();
                dbWait += now.dbWaitMs() - before.dbWaitMs();
            }
            double seconds = before == null ? 0 : (now.atNanos() - before.atNanos()) / 1e9;
            if (seconds <= 0) {
                continue;
            }
            if (now.requests() != null && before.requests() != null && now.requests() >= before.requests()) {
                double count = now.requests() - before.requests();
                served = true;
                rps += count / seconds;
                requests += count;
                requestSeconds += (now.requestSeconds() == null ? 0 : now.requestSeconds())
                        - (before.requestSeconds() == null ? 0 : before.requestSeconds());
            }
        }
        return new Monitoring.Sample(second, users, pods.size(), average(cpu), max(cpu), average(memory), max(memory),
                Stats.round(cpuMilli), Stats.round(memoryMiB), rounded(heapMiB), max(heapPercent), max(gcPercent),
                max(threads), served ? rounded(rps) : null,
                requests > 0 ? rounded(1000 * requestSeconds / requests) : null, dbActive, dbAwaiting,
                dbAcquired > 0 ? rounded(dbWait / dbAcquired) : null);
    }

    private static Double rounded(Double value) {
        return value == null ? null : (Double) Stats.round(value);
    }

    private static Double average(List<Double> values) {
        return values.isEmpty() ? null
                : (Double) Stats.round(values.stream().mapToDouble(Double::doubleValue).average().orElse(0));
    }

    private static Double max(List<Double> values) {
        return values.isEmpty() ? null
                : (Double) Stats.round(values.stream().mapToDouble(Double::doubleValue).max().orElse(0));
    }

    public List<Monitoring.Result> results() {
        return series.stream().map(s -> {
            var t = s.target;
            var samples = List.copyOf(s.samples);
            var cpu = samples.stream().map(Monitoring.Sample::cpuMax).filter(v -> v != null)
                    .max(Double::compare).orElse(null);
            var memory = samples.stream().map(Monitoring.Sample::memoryMax).filter(v -> v != null)
                    .max(Double::compare).orElse(null);
            int restarts;
            {
                restarts = s.restarts.values().stream().mapToInt(v -> Math.max(0, v[1] - v[0])).sum();
            }
            return new Monitoring.Result(t.id(), t.name(), t.role(), cpu, memory, restarts,
                    samples.stream().mapToInt(Monitoring.Sample::pods).max().orElse(0), s.error, samples);
        }).toList();
    }
}
