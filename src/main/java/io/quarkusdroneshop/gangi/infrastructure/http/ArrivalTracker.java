package io.quarkusdroneshop.gangi.infrastructure.http;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import io.quarkusdroneshop.gangi.domain.dataproduct.HopStat;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductStat;
import io.quarkusdroneshop.gangi.domain.dataproduct.SchemaCheck;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.load.StatsDelta;
import io.quarkusdroneshop.gangi.domain.report.Thinning;
import io.quarkusdroneshop.gangi.domain.scenario.Step;

/**
 * データ到達の確認。送ったデータが利用側の API に現れるまでの時間を、途中の地点も含めて測る。
 * 仮想ユーザーは待たせず、確認は別のスレッドで行う。
 */
public final class ArrivalTracker {
    /** 同時に確認する上限。超えた分は「確認していない」に数える。 */
    private static final int MAX_PENDING = 200;

    /** 確認する地点1つ。最後の地点が到着先。 */
    record Probe(String name, HttpRequest request, String expect) {
    }

    /** 確認1件分。送った時点の値を差し込み済み。schema は契約を確かめないとき null。 */
    public record Check(List<Probe> probes, long sent, int timeoutSeconds, HttpRequest schema, String schemaRoot) {
    }

    /** times は地点ごとの到達までの時間（届かなければ -1）。body は到着先の応答。 */
    public record Outcome(boolean arrived, boolean duplicate, long latencyNanos, String error, long[] times,
            String body) {
    }

    /** 実行中の画面に出す、1回の記録。件/秒は前の記録からの分、p95Ms はその間に届いたものが無ければ null。 */
    public record LivePoint(int second, int users, double arrived, double lost, Double valueMs) {
    }

    /** 実行中の画面に出す、データプロダクトごとの到着状況。error は一番新しい未着の理由。 */
    public record Live(String product, long checked, long arrived, long lost, long pending, long skipped,
            int percentile, double valueMs,
            double sloSeconds, double maxLostPercent, String error, List<LivePoint> points) {
    }

    /** 途中の地点の、前に取り出してからの分。 */
    public record PointDelta(String name, StatsDelta fromSend, StatsDelta segment) {
    }

    /** データプロダクトの、前に取り出してからの分。pending は増減。 */
    public record ProductDelta(String product, long arrived, long lost, long duplicates, long skipped, long validated,
            long violations, long pending, String error, StatsDelta latency, List<PointDelta> points,
            List<String> samples) {
    }

    /** データプロダクトごとの集計。基準は、同じ名前のうち最も厳しいものを使う。 */
    private static final class ProductState {
        final Stats latency = new Stats();
        final List<String> points = new ArrayList<>();
        final List<Stats> fromSend = new ArrayList<>();
        final List<Stats> segment = new ArrayList<>();
        final Set<String> samples = new java.util.LinkedHashSet<>();
        long arrived;
        long lost;
        long duplicates;
        long skipped;
        long validated;
        public long violations;
        boolean contract;
        double sloSeconds = Double.MAX_VALUE;
        double maxLostPercent = 100;
        boolean noDuplicates;
        long pending;
        /** 司令役に送った時点の pending。差分を送る。 */
        long reportedPending;
        String error;
        Stats interval = new Stats();
        long intervalLost;
        final java.util.Deque<LivePoint> history = new java.util.ArrayDeque<>();
    }

    private final HttpClient http;
    private final Map<String, ProductState> products = new LinkedHashMap<>();
    private final Semaphore pending = new Semaphore(MAX_PENDING);
    private final Set<Thread> running = ConcurrentHashMap.newKeySet();
    private final Map<String, SchemaCheck> schemas = new ConcurrentHashMap<>();
    private final Map<String, Long> errors;
    private volatile boolean closed;

    /** 到達時間の評価に使う値。テストで選んだパーセンタイル。 */
    private final int percentile;

    public ArrivalTracker(HttpClient http, List<Step> steps, Map<String, Long> errors, int percentile) {
        this.percentile = percentile;
        this.http = http;
        this.errors = errors;
        for (var step : steps) {
            var a = step.arrival();
            if (a == null) {
                continue;
            }
            var p = products.computeIfAbsent(name(step), k -> new ProductState());
            p.sloSeconds = Math.min(p.sloSeconds, a.sloSeconds());
            p.maxLostPercent = Math.min(p.maxLostPercent, a.maxLostPercent());
            p.noDuplicates |= a.noDuplicates();
            p.contract |= !a.schemaUrl().isBlank();
        }
    }

    public static String name(Step step) {
        var product = step.arrival().product();
        return product == null || product.isBlank() ? step.name() : product.strip();
    }

    /** ステップが成功した直後に呼ぶ。client が持つ値（注文番号など）を、この場で差し込む。 */
    public void track(Step step, ScenarioClient client, long sent) {
        var name = name(step);
        var product = products.get(name);
        Check check;
        try {
            check = client.arrivalCheck(step.arrival(), sent);
        } catch (IllegalArgumentException | IllegalStateException e) {
            record(name, product, null, new Outcome(false, false, 0, e.getMessage(), new long[0], null));
            return;
        }
        if (closed || !pending.tryAcquire()) {
            synchronized (product) {
                product.skipped++;
            }
            return;
        }
        synchronized (product) {
            product.pending++;
        }
        var thread = Thread.ofVirtual().unstarted(() -> {
            try {
                record(name, product, check, await(http, check));
            } catch (InterruptedException e) {
                synchronized (product) {
                    product.skipped++;
                }
            } finally {
                synchronized (product) {
                    product.pending--;
                }
                pending.release();
                running.remove(Thread.currentThread());
            }
        });
        running.add(thread);
        thread.start();
    }

    /** 全地点に届くか時間切れになるまで問い合わせる。間隔は 0.1 秒から 1 秒まで広げる。 */
    public static Outcome await(HttpClient http, Check check) throws InterruptedException {
        long deadline = check.sent() + check.timeoutSeconds() * 1_000_000_000L;
        long interval = 100;
        int last = check.probes().size() - 1;
        long[] times = new long[last + 1];
        Arrays.fill(times, -1);
        String error = "応答がありません";
        String body = null;
        boolean duplicate = false;
        while (true) {
            for (int i = 0; i <= last; i++) {
                if (times[i] >= 0) {
                    continue;
                }
                var probe = check.probes().get(i);
                try {
                    var response = http.send(probe.request(), HttpResponse.BodyHandlers.ofString());
                    var text = response.body();
                    int status = response.statusCode();
                    if (status >= 200 && status < 300 && text.contains(probe.expect())) {
                        times[i] = System.nanoTime() - check.sent();
                        if (i == last) {
                            body = text;
                            int first = probe.expect().isEmpty() ? -1 : text.indexOf(probe.expect());
                            duplicate = first >= 0
                                    && text.indexOf(probe.expect(), first + probe.expect().length()) >= 0;
                        }
                    } else if (i == last) {
                        // 404 は「まだ届いていない」。それ以外は設定の間違いに気づけるように残す
                        error = status == 404 || status < 300 ? "時間内に届きませんでした" : "HTTP " + status;
                    }
                } catch (IOException e) {
                    if (i == last) {
                        error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    }
                }
            }
            boolean all = Arrays.stream(times).allMatch(t -> t >= 0);
            if (all || System.nanoTime() + interval * 1_000_000L >= deadline) {
                boolean arrived = times[last] >= 0;
                return new Outcome(arrived, duplicate, arrived ? times[last] : 0, arrived ? null : error, times, body);
            }
            Thread.sleep(interval);
            interval = Math.min(1000, interval * 3 / 2);
        }
    }

    /** 契約の違反。スキーマを読めないときは、それを違反として返す。 */
    public static List<String> violations(HttpClient http, Check check, String body, Map<String, SchemaCheck> cache)
            throws InterruptedException {
        var key = check.schema().uri().toString();
        var schema = cache.get(key);
        if (schema == null) {
            try {
                var response = http.send(check.schema(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    return List.of("スキーマを取得できません: HTTP " + response.statusCode());
                }
                schema = new SchemaCheck(response.body());
                cache.put(key, schema);
            } catch (IOException | IllegalArgumentException e) {
                return List.of("スキーマを取得できません: " + e.getMessage());
            }
        }
        return schema.check(body, check.schemaRoot());
    }

    private void record(String name, ProductState product, Check check, Outcome outcome) {
        List<String> problems = null;
        if (check != null && check.schema() != null && outcome.arrived()) {
            try {
                problems = violations(http, check, outcome.body(), schemas);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (product) {
            if (check != null) {
                points(product, check, outcome);
            }
            if (problems != null) {
                product.validated++;
                if (!problems.isEmpty()) {
                    product.violations++;
                    problems.stream().filter(x -> product.samples.size() < 5).forEach(product.samples::add);
                }
            }
            if (outcome.arrived()) {
                product.arrived++;
                product.latency.add(outcome.latencyNanos(), true);
                product.interval.add(outcome.latencyNanos(), true);
                if (outcome.duplicate()) {
                    product.duplicates++;
                }
            } else {
                product.lost++;
                product.intervalLost++;
                product.error = outcome.error();
                var key = "到達確認 " + name + ": " + outcome.error();
                if (errors.size() < 50 || errors.containsKey(key)) {
                    errors.merge(key, 1L, Long::sum);
                }
            }
        }
    }

    /** 途中の地点がある場合の、地点ごとの時間と区間の時間。 */
    private static void points(ProductState p, Check check, Outcome outcome) {
        if (check.probes().size() < 2) {
            return;
        }
        for (int i = 0; i < check.probes().size(); i++) {
            var name = check.probes().get(i).name();
            int at = point(p, name);
            long time = outcome.times()[i];
            long before = i == 0 ? 0 : outcome.times()[i - 1];
            if (time >= 0) {
                p.fromSend.get(at).add(time, true);
                if (before >= 0) {
                    p.segment.get(at).add(Math.max(0, time - before), true);
                }
            }
        }
    }

    /** 1秒ごとに呼び、推移を残す。 */
    public void tick(int second, int users, double seconds) {
        for (var p : products.values()) {
            synchronized (p) {
                long arrived = p.interval.requests();
                p.history.add(new LivePoint(second, users, Stats.round(arrived / seconds),
                        Stats.round(p.intervalLost / seconds), arrived == 0 ? null
                        : p.interval.percentileMs(percentile)));
                p.interval = new Stats();
                p.intervalLost = 0;
                if (p.history.size() > Thinning.LIMIT) {
                    p.history.removeFirst();
                }
            }
        }
    }

    public List<Live> live() {
        var out = new ArrayList<Live>();
        products.forEach((name, p) -> {
            synchronized (p) {
                out.add(new Live(name, p.arrived + p.lost, p.arrived, p.lost, p.pending, p.skipped,
                        percentile, p.arrived == 0 ? 0 : p.latency.percentileMs(percentile), p.sloSeconds,
                        p.maxLostPercent, p.error,
                        List.copyOf(p.history)));
            }
        });
        return out;
    }

    /** 終わっていない確認の数。 */
    public int checking() {
        return running.size();
    }

    /** これ以降の分は確認せず、「確認していない」に数える。 */
    public void close() {
        closed = true;
    }

    /** 負荷エージェントが、前に取り出してからの分を司令役に送る。 */
    public List<ProductDelta> drain() {
        var out = new ArrayList<ProductDelta>();
        products.forEach((name, p) -> {
            synchronized (p) {
                var points = new ArrayList<PointDelta>();
                for (int i = 0; i < p.points.size(); i++) {
                    points.add(new PointDelta(p.points.get(i), p.fromSend.get(i).drain(), p.segment.get(i).drain()));
                }
                out.add(new ProductDelta(name, p.arrived, p.lost, p.duplicates, p.skipped, p.validated, p.violations,
                        p.pending - p.reportedPending, p.error, p.latency.drain(), points, List.copyOf(p.samples)));
                p.arrived = 0;
                p.lost = 0;
                p.duplicates = 0;
                p.skipped = 0;
                p.validated = 0;
                p.violations = 0;
                p.reportedPending = p.pending;
            }
        });
        return out;
    }

    /** 司令役が、負荷エージェントの分を足す。 */
    public void merge(List<ProductDelta> deltas) {
        for (var d : deltas) {
            var p = products.get(d.product());
            synchronized (p) {
                p.arrived += d.arrived();
                p.lost += d.lost();
                p.intervalLost += d.lost();
                p.duplicates += d.duplicates();
                p.skipped += d.skipped();
                p.validated += d.validated();
                p.violations += d.violations();
                p.pending += d.pending();
                if (d.error() != null) {
                    p.error = d.error();
                }
                if (d.latency() != null) {
                    p.latency.merge(d.latency());
                    p.interval.merge(d.latency());
                }
                for (var point : d.points()) {
                    int at = point(p, point.name());
                    if (point.fromSend() != null) {
                        p.fromSend.get(at).merge(point.fromSend());
                    }
                    if (point.segment() != null) {
                        p.segment.get(at).merge(point.segment());
                    }
                }
                d.samples().stream().filter(x -> p.samples.size() < 5).forEach(p.samples::add);
            }
        }
    }

    /** 地点の番号。初めての地点は足す。 */
    private static int point(ProductState p, String name) {
        int at = p.points.indexOf(name);
        if (at < 0) {
            at = p.points.size();
            p.points.add(name);
            p.fromSend.add(new Stats());
            p.segment.add(new Stats());
        }
        return at;
    }

    /** テストの終わりに、確認中の分を待つ。 */
    public List<ProductStat> finish() throws InterruptedException {
        closed = true;
        for (var thread : new ArrayList<>(running)) {
            // 各確認は自分の時間切れで終わる
            thread.join();
        }
        var out = new ArrayList<ProductStat>();
        products.forEach((name, p) -> {
            synchronized (p) {
                long checked = p.arrived + p.lost;
                double lostPercent = checked == 0 ? 0 : Stats.round(100.0 * p.lost / checked);
                var latency = p.latency.summary(name, 0);
                double value = p.latency.percentileMs(percentile);
                boolean passed = p.arrived > 0 && lostPercent <= p.maxLostPercent
                        && value <= p.sloSeconds * 1000 && (!p.noDuplicates || p.duplicates == 0)
                        && p.violations == 0;
                var hops = new ArrayList<HopStat>();
                for (int i = 0; i < p.points.size(); i++) {
                    var total = p.fromSend.get(i);
                    hops.add(new HopStat(p.points.get(i), total.requests(), total.percentileMs(50),
                            total.p95Ms(), p.segment.get(i).p95Ms(), total.percentileMs(percentile),
                            p.segment.get(i).percentileMs(percentile)));
                }
                out.add(new ProductStat(name, checked, p.arrived, p.lost, lostPercent, p.duplicates, p.skipped,
                        latency.p50Ms(), latency.p95Ms(), latency.maxMs(), p.sloSeconds, p.maxLostPercent,
                        p.noDuplicates, passed, hops, p.contract, p.validated, p.violations, List.copyOf(p.samples),
                        percentile, value));
            }
        });
        return out;
    }
}
