package io.quarkusdroneshop.gangi.infrastructure.run;

import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import io.quarkusdroneshop.gangi.domain.dataproduct.Product;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductCheck;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductStat;
import io.quarkusdroneshop.gangi.domain.dataproduct.Trino;
import io.quarkusdroneshop.gangi.domain.load.LevelPlan;
import io.quarkusdroneshop.gangi.domain.load.LimitSearch;
import io.quarkusdroneshop.gangi.domain.load.Point;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.load.ScenarioStat;
import io.quarkusdroneshop.gangi.domain.load.Segment;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.load.StepStat;
import io.quarkusdroneshop.gangi.domain.monitoring.Disk;
import io.quarkusdroneshop.gangi.domain.monitoring.DiskResult;
import io.quarkusdroneshop.gangi.domain.monitoring.Lag;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.domain.monitoring.Network;
import io.quarkusdroneshop.gangi.domain.monitoring.Render;
import io.quarkusdroneshop.gangi.domain.monitoring.WatchStat;
import io.quarkusdroneshop.gangi.domain.report.Analysis;
import io.quarkusdroneshop.gangi.domain.report.Judge;
import io.quarkusdroneshop.gangi.domain.report.Report;
import io.quarkusdroneshop.gangi.domain.report.Thinning;
import io.quarkusdroneshop.gangi.domain.report.Trends;
import io.quarkusdroneshop.gangi.domain.scenario.Csv;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.infrastructure.external.Recorder;
import io.quarkusdroneshop.gangi.infrastructure.external.TrinoClient;
import io.quarkusdroneshop.gangi.infrastructure.http.ArrivalTracker;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.ConnectProbe;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.Connections;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.DiskMonitor;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.LagMonitor;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.PodMonitor;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.ProductMonitor;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.RenderMonitor;

/** 1回分のテスト。仮想ユーザーは仮想スレッドで動かす。 */
public class LoadRun {
    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(LoadRun.class);

    private final String id = UUID.randomUUID().toString().substring(0, 8);
    private final List<Part> parts;
    /** 全シナリオのステップを順に並べたもの。集計はこの番号で行う。 */
    private final List<Step> steps = new ArrayList<>();
    private final List<String> stepNames = new ArrayList<>();
    private final int[] offsets;
    private final List<List<Map<String, String>>> rows = new ArrayList<>();
    private final String name;
    /** シナリオごとの実行回数と失敗回数。 */
    private final LongAdder[] runs;
    private final LongAdder[] failures;
    private final String baseUrls;
    private final RunConfig config;
    private final List<Integer> levels;
    private final Consumer<Report> onFinish;
    private final HttpClient http = ScenarioClient.newHttpClient();
    private final ArrivalTracker arrivals;
    /** 他ドメインへの影響を見るシナリオと、コンシューマーラグ。指定がなければ空と null。 */
    private final List<Watcher> watchers = new ArrayList<>();
    private final List<LagMonitor> lags = new ArrayList<>();
    private final List<DiskMonitor> disks = new ArrayList<>();
    private ProductMonitor products;
    private RenderMonitor render;
    private final java.util.Set<String> orderIds = ConcurrentHashMap.newKeySet();
    private volatile String stageNote;
    private final Judge judge;
    private final LoadGenerator generator;
    private final List<Segment> segments = new ArrayList<>();
    private final List<Stats> stepStats = new ArrayList<>();
    private final List<Point> series = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Map<String, Long> errors = new ConcurrentHashMap<>();
    private final Stats totalStats = new Stats();
    private final Map<String, Long> statuses = new ConcurrentHashMap<>();
    private final Instant startedAt = Instant.now();
    private final long startNanos = System.nanoTime();
    private volatile Segment current;
    private volatile Stats interval = new Stats();
    private final LongAdder intervalPages = new LongAdder();
    private final LongAdder intervalReceived = new LongAdder();
    private final LongAdder intervalSent = new LongAdder();
    private final LongAdder totalPages = new LongAdder();
    private volatile int target;
    private volatile boolean running = true;
    private volatile boolean hold;
    private volatile String stopReason;
    private volatile long levelStarted;
    private volatile Report report;
    private final LimitSearch search;
    private long lastTick = System.nanoTime();

    /** 停止されたら探索を抜ける。 */
    private static final class Stopped extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
    private double cpuMax;
    private volatile long probeEnds;
    private ConnectProbe connect;
    private final PodMonitor monitor;

    LoadRun(List<Part> parts, RunConfig config, PodMonitor monitor, Consumer<Report> onFinish) {
        this.parts = parts;
        this.config = config;
        this.monitor = monitor;
        this.onFinish = onFinish;
        this.levels = LevelPlan.levels(config.startUsers(), config.maxUsers(), config.minIncrement(),
                config.maxIncrement(), config.seed());
        this.search = config.mode().equals("limit") ? new LimitSearch() : null;
        boolean mixed = parts.size() > 1;
        int total = parts.stream().mapToInt(Part::weight).sum();
        this.offsets = new int[parts.size()];
        var names = new ArrayList<String>();
        for (int i = 0; i < parts.size(); i++) {
            var scenario = parts.get(i).scenario();
            offsets[i] = steps.size();
            rows.add(Csv.parse(scenario.csv()));
            for (var step : scenario.steps()) {
                steps.add(step);
                stepNames.add(mixed ? scenario.name() + "：" + step.name() : step.name());
                stepStats.add(new Stats());
            }
            names.add(mixed ? scenario.name() + " " + Math.round(100.0 * parts.get(i).weight() / total) + "%"
                    : scenario.name());
        }
        this.arrivals = new ArrivalTracker(http, steps, errors, config.percentile());
        this.name = String.join(" + ", names);
        this.runs = java.util.stream.Stream.generate(LongAdder::new).limit(parts.size()).toArray(LongAdder[]::new);
        this.failures = java.util.stream.Stream.generate(LongAdder::new).limit(parts.size()).toArray(LongAdder[]::new);
        this.baseUrls = parts.stream().map(p -> p.base().toString()).distinct()
                .collect(java.util.stream.Collectors.joining("、"));
        this.judge = new Judge(steps, stepNames, config);
        this.generator = new LoadGenerator(http, parts, rows, offsets, stepNames, config.thinking(), new Collector());
    }

    public boolean searching() {
        return search != null;
    }

    void watch(Scenario scenario, URI base) {
        watchers.add(new Watcher(scenario, base, http, config.percentile(), parts.get(0).registered()));
    }

    void lag(Lag target, java.net.http.HttpRequest request) {
        lags.add(new LagMonitor(http, target, request));
    }

    void disk(Disk target) {
        disks.add(new DiskMonitor(http, target));
    }

    void products(List<Trino> trinos, List<Product> targets) {
        var sites = new HashMap<String, TrinoClient>();
        trinos.forEach(t -> sites.put(t.site(), new TrinoClient(http, t)));
        products = new ProductMonitor(sites, targets);
    }

    void render(Recorder recorder, tools.jackson.databind.ObjectMapper mapper, List<String> allowedHosts) {
        var measured = new ArrayList<RenderMonitor.Part>();
        for (int i = 0; i < parts.size(); i++) {
            measured.add(new RenderMonitor.Part(parts.get(i).scenario(), offsets[i]));
        }
        render = new RenderMonitor(recorder, mapper, allowedHosts, measured, stepNames);
    }

    /** 欠落を調べるために、取り出した注文番号を覚える。SQL に入れるので、使える文字を限る。 */
    private void remember(ScenarioClient client) {
        if (products != null && products.needsOrderIds() && orderIds.size() < 5000) {
            var value = client.var(config.orderIdVar());
            if (value != null && value.matches("[A-Za-z0-9_\\-]{1,64}")) {
                orderIds.add(value);
            }
        }
    }

    void start() {
        connect = new ConnectProbe(parts.stream().map(Part::base).toList(), () -> target);
        // 基準を測る場合は、測り終わってから負荷をかける
        if (search == null && !spiking() && watchers.isEmpty()) {
            setTarget(levels.get(0));
        }
        monitor.start(() -> target);
        Thread.ofVirtual().name("gangi-controller").start(this::control);
    }

    private void control() {
        try {
            lags.forEach(LagMonitor::start);
            disks.forEach(DiskMonitor::start);
            if (products != null) {
                products.start();
            }
            connect.start();
            if (!watchers.isEmpty()) {
                measureBaseline();
            }
            // 負荷をかけ始めてから測る
            if (render != null) {
                render.start(() -> target, () -> running);
            }
            if (spiking()) {
                spike();
            } else if (search == null) {
                ramp();
            } else {
                search.run(levels, config.maxUsers(), config.precision(), config.repeats(), config.stepSeconds(),
                        config.soakSeconds(), this::probe);
                stop(search.result().reachedMax() ? "最大人数まで目標内" : "限界の測定が終了");
            }
        } catch (Stopped e) {
            // 停止済み。理由は stop() が記録している
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop("中断");
        } catch (RuntimeException e) {
            LOG.error("load run failed", e);
            stop("内部エラー: " + e.getMessage());
        } finally {
            finish();
        }
    }

    /** 負荷をかける前に、影響を見るシナリオだけを流す。 */
    private void measureBaseline() throws InterruptedException {
        stageNote = "他ドメインの基準を測っています";
        watchers.forEach(Watcher::start);
        long until = System.nanoTime() + config.baselineSeconds() * 1_000_000_000L;
        while (running && System.nanoTime() < until) {
            Thread.sleep(100);
        }
        stageNote = null;
        if (!running) {
            throw new Stopped();
        }
        watchers.forEach(Watcher::beginLoad);
        lastTick = System.nanoTime();
        if (search == null && !spiking()) {
            levelStarted = System.nanoTime();
            setTarget(levels.get(0));
        }
    }

    boolean spiking() {
        return config.mode().equals("spike");
    }

    /** スパイクテスト：ふだんの人数で流し、一気に増やして、ふだんの人数に戻す。急増を保つ時間は soakSeconds。 */
    private void spike() throws InterruptedException {
        stay(config.startUsers(), Analysis.BEFORE, config.stepSeconds());
        stay(config.maxUsers(), Analysis.SPIKE, config.soakSeconds());
        stay(config.startUsers(), Analysis.AFTER, config.stepSeconds());
        stop("スパイクの流れをすべて実行");
    }

    private void stay(int count, String phase, int seconds) throws InterruptedException {
        var segment = new Segment(count, phase, 0, true);
        open(segment);
        long left = seconds * 1_000_000_000L;
        long last = System.nanoTime();
        while (running && left > 0) {
            Thread.sleep(100);
            tickIfDue();
            long now = System.nanoTime();
            // 一時停止の間は、残り時間を減らさない
            if (!hold) {
                left -= now - last;
            }
            last = now;
        }
        if (!running) {
            throw new Stopped();
        }
        // 返ってこないリクエストも、この区間の遅い応答として数える
        addSlowPending(segment);
    }

    /** 通常テスト：段を順に上げる。 */
    private void ramp() throws InterruptedException {
        while (running) {
            Thread.sleep(100);
            long now = System.nanoTime();
            tickIfDue();
            if (hold) {
                levelStarted = now;
            } else if (running && now - levelStarted >= config.stepSeconds() * 1_000_000_000L) {
                var next = levels.stream().filter(l -> l > target).findFirst();
                if (next.isPresent()) {
                    setTarget(next.get());
                } else {
                    stop("予定した負荷レベルをすべて実行");
                }
            }
        }
    }

    /** 限界探索の1回分。回復のために人数を落としてから、指定の人数をかけて判定する。 */
    private boolean probe(String phase, int count, int seconds) {
        try {
            int cooldown = phase.equals("粗く探す") ? 0 : config.cooldownSeconds();
            probeEnds = System.nanoTime() + (cooldown + seconds) * 1_000_000_000L;
            if (!phase.equals("粗く探す") && config.cooldownSeconds() > 0) {
                int rest = Math.min(config.startUsers(), Math.max(1, count / 4));
                open(new Segment(rest, "回復", 0, false));
                await(config.cooldownSeconds(), false);
            }
            var segment = new Segment(count, phase, Math.min(5, seconds / 5), true);
            open(segment);
            boolean erroring = await(seconds, config.autoStop());
            addSlowPending(segment);
            synchronized (this) {
                closeSegment();
            }
            return !erroring && segment.stats().requests() > 0 && judge.passes(segment, displayed(segment));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop("中断");
            throw new Stopped();
        }
    }

    /** 指定秒数待つ。watchErrors ならエラーが続いた時点で打ち切って true。 */
    private boolean await(int seconds, boolean watchErrors) throws InterruptedException {
        long until = System.nanoTime() + seconds * 1_000_000_000L;
        int from = series.size();
        while (running && System.nanoTime() < until) {
            Thread.sleep(100);
            tickIfDue();
            if (watchErrors && errorsOver(from)) {
                return true;
            }
        }
        if (!running) {
            throw new Stopped();
        }
        return false;
    }

    /** 目標時間を超えても返らない分を数える（固まった対象を「速い」と判定しないため）。 */
    private void addSlowPending(Segment segment) {
        long now = System.nanoTime();
        generator.forEachPending((sent, step) -> {
            if (now - sent > judge.goal(step) * 1e9) {
                segment.add(step, now - sent, true);
            }
        });
    }

    private boolean byRamp() {
        return search == null && !spiking();
    }

    /** その時刻に送ったリクエストが属する段。 */
    private synchronized Segment sentIn(long sent) {
        for (int i = segments.size() - 1; i >= 0; i--) {
            if (sent >= segments.get(i).startNanos()) {
                return segments.get(i);
            }
        }
        return null;
    }

    /** その負荷レベルの間に測った表示時間。測らないテストは空。 */
    private Map<Integer, List<Double>> displayed(Segment segment) {
        return render == null ? Map.of() : render.during(segment.measureFrom(), segment.endOrNow());
    }

    private void tickIfDue() {
        long now = System.nanoTime();
        if (now - lastTick >= 1_000_000_000L) {
            tick((now - lastTick) / 1e9);
            lastTick = now;
            // 段の切り替えと重ならないように、1秒の余裕を持たせる
            if (config.maxSeconds() > 0 && now - startNanos >= (config.maxSeconds() + 1) * 1_000_000_000L) {
                stop("指定した完了時間になったので終了");
            }
        }
    }

    private java.util.Set<Integer> targetPorts() {
        return parts.stream().map(Part::base)
                .map(u -> u.getPort() > 0 ? u.getPort() : "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80)
                .collect(java.util.stream.Collectors.toSet());
    }

    /** 直近10秒（from 以降）のエラー率が10%を超えたか。 */
    private boolean errorsOver(int from) {
        double requests = 0;
        double failed = 0;
        for (var p : series.subList(Math.max(from, series.size() - 10), series.size())) {
            requests += p.rps();
            failed += p.rps() * p.errorPercent() / 100;
        }
        return requests >= 20 && failed / requests > 0.10;
    }

    private void tick(double seconds) {
        var stats = interval;
        interval = new Stats();
        arrivals.tick((int) ((System.nanoTime() - startNanos) / 1_000_000_000L), target, seconds);
        series.add(new Point((int) ((System.nanoTime() - startNanos) / 1_000_000_000L), target,
                stats.p95Ms(), Stats.round(stats.requests() / seconds), stats.errorPercent(), stats.avgMs(),
                stats.percentileMs(50), stats.percentileMs(99), stats.percentileMs(90),
                Stats.round(intervalPages.sumThenReset() / seconds), Connections.open(targetPorts()),
                        generator.pending(),
                Stats.round(intervalReceived.sumThenReset() / 1e6 / seconds),
                Stats.round(intervalSent.sumThenReset() / 1e6 / seconds)));
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            cpuMax = Math.max(cpuMax, os.getProcessCpuLoad() * 100);
        }
        // 限界探索では、エラーが増えた段は不合格にして探索を続ける
        if (search == null && config.autoStop() && errorsOver(0)) {
            stop("エラー率が10%を超えたため自動停止");
        }
    }

    /** 人数を変える。段の区切りにもなる。 */
    public synchronized void setTarget(int count) {
        if (running) {
            open(new Segment(count, null, 0, true));
        }
    }

    private synchronized void open(Segment segment) {
        if (!running) {
            throw new Stopped();
        }
        closeSegment();
        int count = segment.users();
        target = count;
        current = segment;
        segments.add(segment);
        levelStarted = System.nanoTime();
        // 一斉に送り始めないようにずらす
        generator.setTarget(count, (int) Math.max(1000, (segment.measureFrom() - segment.startNanos()) / 1_000_000));
    }

    public void hold(boolean value) {
        hold = value;
    }

    public synchronized void stop(String reason) {
        if (running) {
            // 目標時間を超えても返っていない分は、送った段の遅い応答として数える
            if (byRamp()) {
                long now = System.nanoTime();
                generator.forEachPending((sent, step) -> {
                    var segment = sentIn(sent);
                    if (segment != null && sent >= segment.measureFrom() && now - sent > judge.goal(step) * 1e9) {
                        segment.add(step, now - sent, true);
                        segment.countUnanswered();
                    }
                });
            }
            running = false;
            stopReason = reason;
            closeSegment();
            generator.stop();
        }
    }

    private void closeSegment() {
        if (current != null) {
            current.close();
        }
    }

    /** 負荷を出す部分から結果を受け取り、区間と全体の集計に入れる。 */
    private final class Collector implements LoadGenerator.Results {
        @Override
        public void completed(int step, long sent, ScenarioClient.Result result) {
            var now = current;
            if (now != null && System.nanoTime() >= now.measureFrom()) {
                now.countDone();
            }
            // 通常テストは、応答が1段より長くかかっても、送った段（送った時の人数）に数える。
            // 限界の測定とスパイクは区間ごとにその場で判定するので、区間内に返った分だけを数える
            var segment = byRamp() ? sentIn(sent) : now;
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
            totalStats.add(result.nanos(), result.ok());
            statuses.merge(result.status() == 0 ? "応答なし" : String.valueOf(result.status()), 1L, Long::sum);
        }

        @Override
        public void scenarioEnded(int scenario, boolean failed) {
            runs[scenario].increment();
            if (failed) {
                failures[scenario].increment();
            }
        }

        @Override
        public void failed(String message) {
            recordError(message);
        }

        @Override
        public void succeeded(Step step, ScenarioClient client, long sent) {
            remember(client);
            if (step.arrival() != null) {
                arrivals.track(step, client, sent);
            }
        }
    }

    private void recordError(String message) {
        var key = message.length() > 200 ? message.substring(0, 200) : message;
        if (errors.size() < 50 || errors.containsKey(key)) {
            errors.merge(key, 1L, Long::sum);
        }
    }

    private void finish() {
        try {
            monitor.stop();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        List<Segment> done;
        synchronized (this) {
            done = new ArrayList<>(segments);
        }
        if (products != null) {
            try {
                products.stopSampling();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        List<ProductStat> arrived = List.of();
        try {
            arrived = arrivals.finish();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        var watches = new ArrayList<WatchStat>();
        for (var w : watchers) {
            try {
                watches.add(w.finish());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        var lagResults = lags.stream().map(LagMonitor::finish).toList();
        var diskResults = new ArrayList<DiskResult>();
        for (var d : disks) {
            try {
                diskResults.add(d.finish());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Network network = null;
        try {
            network = connect.finish(statuses.getOrDefault("応答なし", 0L));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Render rendered = null;
        if (render != null) {
            try {
                rendered = render.finish();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        var stages = done.stream().filter(s -> s.measured() && s.stats().requests() > 0)
                .map(s -> judge.stage(s, displayed(s), byRamp())).toList();
        double total = (System.nanoTime() - startNanos) / 1e9;
        var summaries = new ArrayList<StepStat>();
        for (int i = 0; i < stepStats.size(); i++) {
            summaries.add(stepStats.get(i).summary(stepNames.get(i), total)
                    .withGoal(judge.stepGoals() ? judge.goal(i) : null));
        }
        var checks = evaluateProducts();
        report = Analysis.report(id, name, baseUrls, startedAt.toString(),
                (int) ((System.nanoTime() - startNanos) / 1_000_000_000L), config, stopReason,
                Stats.round(cpuMax), stages, summaries, Thinning.series(series), Map.copyOf(errors),
                Thinning.monitors(monitor.results()), search == null ? null : search.result(),
                totalStats.summary("全体", total), Map.copyOf(statuses), scenarioStats(), arrived, watches, lagResults,
                diskResults, totalPages.sum(),
                Trends.of(disks.stream().map(DiskMonitor::series).toList(), monitor.results(), series), network,
                checks).withRender(rendered);
        http.shutdownNow();
        onFinish.accept(report);
    }

    /** 下流への反映を待ってから、データプロダクトを評価する。 */
    private List<ProductCheck> evaluateProducts() {
        if (products == null) {
            return List.of();
        }
        try {
            stageNote = "データプロダクトへの反映を待っています";
            Thread.sleep(config.settleSeconds() * 1000L);
            stageNote = "データプロダクトを評価しています";
            return products.evaluate(orderIds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        }
    }

    private List<ScenarioStat> scenarioStats() {
        int weights = parts.stream().mapToInt(Part::weight).sum();
        var result = new ArrayList<ScenarioStat>();
        for (int i = 0; i < parts.size(); i++) {
            result.add(new ScenarioStat(parts.get(i).scenario().name(),
                    (int) Math.round(100.0 * parts.get(i).weight() / weights), runs[i].sum(), failures[i].sum()));
        }
        return result;
    }

    public record Status(String id, String scenarioName, boolean running, boolean finished, boolean hold, int users,
            int maxUsers, int stage, int elapsedSeconds, int nextInSeconds, String stopReason,
            RunConfigView config, List<Point> series, Map<String, Long> errors, List<Monitoring.Result> monitors,
            String mode, String phase, String note, Long lag, List<LagNow> lags, List<DiskResult> disks,
            long requests, long failed, long pageViews, long scenarioRuns,
            Integer remainingSeconds, boolean remainingExact, List<ArrivalTracker.Live> arrivals) {
    }

    /** 監視先ごとの、直近のラグ。まだ読めていなければ value は null。 */
    public record LagNow(String name, Long value) {
    }

    /** 監視先すべての合計。1つも読めていなければ null。 */
    private Long lagTotal() {
        var values = lags.stream().map(LagMonitor::latest).filter(java.util.Objects::nonNull).toList();
        return values.isEmpty() ? null : values.stream().mapToLong(Long::longValue).sum();
    }

    public record RunConfigView(double goalP95Seconds, double maxErrorPercent, int percentile) {
    }

    public synchronized Status status() {
        long now = System.nanoTime();
        // 残り時間。通常テストは予定どおりに決まり、限界の測定は見込み
        Integer remaining = null;
        boolean exact = false;
        if (running && !hold) {
            if (spiking()) {
                int phase = segments.size();
                int ahead = phase <= 1 ? config.soakSeconds() + config.stepSeconds() : phase == 2
                        ? config.stepSeconds() : 0;
                int length = phase == 2 ? config.soakSeconds() : config.stepSeconds();
                remaining = (int) (ahead + Math.max(0, length - (now - levelStarted) / 1_000_000_000L));
            } else if (search == null) {
                long after = levels.stream().filter(l -> l > target).count() * config.stepSeconds();
                remaining = (int) (after + Math.max(0, config.stepSeconds() - (now - levelStarted) / 1_000_000_000L));
                exact = true;
            } else if (probeEnds > 0) {
                remaining = (int) (Math.max(0, probeEnds - now) / 1_000_000_000L
                        + search.probesAhead() * (long) (config.stepSeconds() + config.cooldownSeconds())
                        + (search.soakAhead() ? config.soakSeconds() : 0));
            }
        }
        if (running && config.maxSeconds() > 0) {
            int cap = (int) Math.max(0, config.maxSeconds() - (now - startNanos) / 1_000_000_000L);
            if (remaining == null || cap <= remaining) {
                remaining = cap;
                exact = true;
            }
        }
        return new Status(id, name, running, report != null, hold, target, config.maxUsers(),
                segments.size(), (int) ((now - startNanos) / 1_000_000_000L),
                (int) Math.max(0, config.stepSeconds() - (now - levelStarted) / 1_000_000_000L), stopReason,
                new RunConfigView(config.goalP95Seconds(), config.maxErrorPercent(), config.percentile()),
                Thinning.series(series),
                Map.copyOf(errors), Thinning.monitors(monitor.results()), config.mode(), current == null ? null
                : current.phase(),
                stageNote != null ? stageNote : search == null ? null : search.note(),
                lagTotal(), lags.stream().map(l -> new LagNow(l.name(), l.latest())).toList(),
                disks.stream().map(DiskMonitor::result).toList(),
                totalStats.requests(), totalStats.errors(), totalPages.sum(),
                java.util.Arrays.stream(runs).mapToLong(LongAdder::sum).sum(), remaining, exact, arrivals.live());
    }

    public boolean active() {
        return report == null;
    }
}
