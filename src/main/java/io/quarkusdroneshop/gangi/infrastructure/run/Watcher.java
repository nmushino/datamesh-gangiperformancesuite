package io.quarkusdroneshop.gangi.infrastructure.run;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductStat;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.WatchStat;
import io.quarkusdroneshop.gangi.domain.scenario.Csv;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.infrastructure.http.ArrivalTracker;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;

/**
 * 他ドメインへの影響を見るための利用者1人。負荷をかけないシナリオを1人で繰り返し、
 * 負荷の前（基準）と負荷中の応答時間を比べる。
 */
public final class Watcher {
    private final Scenario scenario;
    private final URI base;
    private final HttpClient http;
    private final Stats baseline = new Stats();
    private final Stats loaded = new Stats();
    private final Map<String, Long> errors = new ConcurrentHashMap<>();
    private final java.util.function.Predicate<String> registered;
    private final ArrivalTracker arrivals;
    private volatile boolean underLoad;
    private volatile boolean running = true;
    private Thread thread;

    Watcher(Scenario scenario, URI base, HttpClient http, int percentile,
            java.util.function.Predicate<String> registered) {
        this.scenario = scenario;
        this.base = base;
        this.http = http;
        this.registered = registered;
        this.arrivals = new ArrivalTracker(http, scenario.steps(), errors, percentile);
    }

    void start() {
        var rows = Csv.parse(scenario.csv());
        thread = Thread.ofVirtual().name("gangi-watch").start(() -> {
            try {
                for (int iteration = 1; running; iteration++) {
                    var vars = new LinkedHashMap<String, String>();
                    if (!rows.isEmpty()) {
                        vars.putAll(rows.get(0));
                    }
                    vars.put("vu", "1");
                    vars.put("iteration", String.valueOf(iteration));
                    iterate(new ScenarioClient(http, base, vars).allow(registered));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void iterate(ScenarioClient client) throws InterruptedException {
        for (var step : scenario.steps()) {
            if (!running) {
                return;
            }
            boolean counted = underLoad;
            long sent = System.nanoTime();
            var result = client.execute(step);
            if (!running) {
                return;
            }
            // 切り替えをまたいだ要求は、どちらにも数えない
            if (counted == underLoad) {
                (counted ? loaded : baseline).add(result.nanos(), result.ok());
            }
            if (result.ok() && counted && step.arrival() != null) {
                arrivals.track(step, client, sent);
            }
            // 相手の負荷にならないように、間を空ける
            Thread.sleep(Math.max(500, step.thinkMinMs()));
            if (!result.ok()) {
                return;
            }
        }
    }

    void beginLoad() {
        underLoad = true;
    }

    public WatchStat finish() throws InterruptedException {
        running = false;
        if (thread != null) {
            thread.interrupt();
            thread.join();
        }
        List<ProductStat> products = arrivals.finish().stream().filter(p -> p.checked() > 0).toList();
        double before = baseline.p95Ms();
        double during = loaded.p95Ms();
        // 応答が 1.5 倍かつ 100ms 以上遅くなる、エラーが増える、SLO を満たさない、のいずれかで影響ありとする
        boolean degraded = loaded.requests() == 0 || baseline.requests() == 0
                || during > Math.max(before * 1.5, before + 100)
                || loaded.errorPercent() > baseline.errorPercent() + 1
                || products.stream().anyMatch(p -> !p.passed());
        return new WatchStat(scenario.name(), base.toString(), baseline.requests(), before,
                baseline.errorPercent(), loaded.requests(), during, loaded.errorPercent(), products, degraded);
    }
}
