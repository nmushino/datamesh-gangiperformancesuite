package io.quarkusdroneshop.gangi.infrastructure.monitoring;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.ToDoubleFunction;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.Render;
import io.quarkusdroneshop.gangi.domain.monitoring.RenderLevel;
import io.quarkusdroneshop.gangi.domain.monitoring.RenderStep;
import io.quarkusdroneshop.gangi.domain.scenario.Csv;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.infrastructure.external.Recorder;
import io.quarkusdroneshop.gangi.infrastructure.http.Preview;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 負荷の間、記録用ブラウザで1人分を繰り返し動かして、画面の表示にかかる時間を測る。
 * 負荷は HTTP の再生なので、JavaScript の実行と画面の描画はここでだけ測れる。測ったテストは、この表示時間で判定する。
 */
public class RenderMonitor {
    /** 1つのステップ・1つの負荷レベルで、これより少ない回数の表示時間は参考値にして、判定に使わない。 */
    public static final int MIN_SAMPLES = 20;
    /** 対象への負担を増やしすぎないように、1回終わるごとに空ける時間。 */
    private static final long PAUSE_MILLIS = 5_000;

    /** 混ぜて実行するシナリオの1本分。names は集計に使うステップ名で、offset はその最初の番号。 */
    public record Part(Scenario scenario, int offset) {
    }

    /** startedAt は測り始めた時刻（System.nanoTime）。どの負荷レベルの値かを決めるのに使う。 */
    record Sample(long startedAt, int users, int step, double responseMs, Double fcpMs, double displayMs,
            double scriptMs, double layoutMs) {
    }

    private final Recorder recorder;
    private final ObjectMapper mapper;
    private final List<String> allowedHosts;
    private final List<Part> parts;
    private final List<String> names;
    private final List<Sample> samples = new ArrayList<>();
    private long runs;
    private long failedRuns;
    private String error;
    private volatile boolean stopped;
    private Thread thread;

    public RenderMonitor(Recorder recorder, ObjectMapper mapper, List<String> allowedHosts, List<Part> parts,
            List<String> names) {
        this.recorder = recorder;
        this.mapper = mapper;
        this.allowedHosts = allowedHosts;
        this.parts = parts;
        this.names = names;
    }

    public void start(IntSupplier users, BooleanSupplier running) {
        thread = Thread.ofVirtual().name("gangi-render").start(() -> {
            for (int n = 0; !stopped && running.getAsBoolean(); n++) {
                measure(n, users.getAsInt());
                try {
                    Thread.sleep(PAUSE_MILLIS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    private void measure(int n, int users) {
        long startedAt = System.nanoTime();
        var part = parts.get(n % parts.size());
        try {
            var rows = Csv.parse(part.scenario().csv());
            var vars = Preview.vars(rows, rows.isEmpty() ? 0 : n % rows.size());
            var body = recorder.post("/measure",
                    Map.of("allowedHosts", allowedHosts, "steps", Preview.replay(part.scenario(), vars)));
            add(startedAt, users, part.offset(), mapper.readTree(body).path("steps"));
        } catch (RuntimeException e) {
            synchronized (this) {
                runs++;
                failedRuns++;
                error = e.getMessage();
            }
        }
    }

    public synchronized void add(long startedAt, int users, int offset, JsonNode steps) {
        boolean failed = false;
        for (var s : steps) {
            int step = offset + s.path("step").asInt();
            if (!s.path("ok").asBoolean()) {
                failed = true;
                error = names.get(step) + ": " + s.path("error").asString("");
                continue;
            }
            samples.add(new Sample(startedAt, users, step, s.path("responseMs").asDouble(),
                    s.path("fcpMs").isNumber() ? s.path("fcpMs").asDouble() : null, s.path("displayMs").asDouble(),
                    s.path("scriptMs").asDouble(), s.path("layoutMs").asDouble()));
        }
        runs++;
        if (failed) {
            failedRuns++;
        }
    }

    /** 期間内に測り始めた表示時間を、ステップごとに返す。 */
    public synchronized Map<Integer, List<Double>> during(long from, long to) {
        var result = new TreeMap<Integer, List<Double>>();
        for (var s : samples) {
            if (s.startedAt() - from >= 0 && to - s.startedAt() >= 0) {
                result.computeIfAbsent(s.step(), k -> new ArrayList<>()).add(s.displayMs());
            }
        }
        return result;
    }

    public static double percentile(List<Double> values, int percent) {
        var sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return Stats.round(sorted[Math.max(0, (int) Math.ceil(percent / 100.0 * sorted.length) - 1)]);
    }

    /** 測っている途中の1回は待ってから集計する。 */
    public Render finish() throws InterruptedException {
        stopped = true;
        if (thread != null) {
            thread.join(30_000);
            thread.interrupt();
        }
        return summary();
    }

    public synchronized Render summary() {
        var byStep = new TreeMap<Integer, List<Sample>>();
        var byUsers = new TreeMap<Integer, List<Sample>>();
        for (var s : samples) {
            byStep.computeIfAbsent(s.step(), k -> new ArrayList<>()).add(s);
            byUsers.computeIfAbsent(s.users(), k -> new ArrayList<>()).add(s);
        }
        var steps = new ArrayList<RenderStep>();
        for (var e : byStep.entrySet()) {
            var list = e.getValue();
            var fcp = list.stream().filter(s -> s.fcpMs() != null).toList();
            steps.add(new RenderStep(e.getKey(), names.get(e.getKey()), list.size(), median(list, Sample::responseMs),
                    fcp.isEmpty() ? null : median(fcp, Sample::fcpMs), median(list, Sample::displayMs),
                    percentile(list, Sample::displayMs, 0.9),
                    percentile(list, Sample::displayMs, 0.95), median(list, Sample::scriptMs),
                    median(list, Sample::layoutMs)));
        }
        var levels = new ArrayList<RenderLevel>();
        for (var e : new LinkedHashMap<>(byUsers).entrySet()) {
            levels.add(new RenderLevel(e.getKey(), e.getValue().size(), median(e.getValue(), Sample::displayMs),
                    median(e.getValue(), Sample::scriptMs)));
        }
        return new Render(runs, failedRuns, steps, levels, error);
    }

    private static double median(List<Sample> list, ToDoubleFunction<Sample> value) {
        return percentile(list, value, 0.5);
    }

    private static double percentile(List<Sample> list, ToDoubleFunction<Sample> value, double p) {
        var sorted = list.stream().mapToDouble(value).sorted().toArray();
        return Stats.round(sorted[Math.max(0, (int) Math.ceil(p * sorted.length) - 1)]);
    }
}
