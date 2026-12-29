package io.quarkusdroneshop.gangi;

import java.util.List;
import java.util.Map;

public final class Model {
    private Model() {
    }

    /** type: regex（1番目のグループ） / json（a.0.b 形式） / header */
    public record Extract(String name, String type, String expr) {
    }

    public record Step(String name, String method, String path, Map<String, String> headers, String body,
            String expectStatus, String expectText, List<Extract> extracts, Integer thinkMinMs, Integer thinkMaxMs, Double goalSeconds, Arrival arrival) {
        public Step(String name, String method, String path, Map<String, String> headers, String body,
                String expectStatus, String expectText, List<Extract> extracts, Integer thinkMinMs,
                Integer thinkMaxMs) {
            this(name, method, path, headers, body, expectStatus, expectText, extracts, thinkMinMs, thinkMaxMs, null, null);
        }

        Step withoutArrival() {
            return new Step(name, method, path, headers, body, expectStatus, expectText, extracts, thinkMinMs,
                    thinkMaxMs, goalSeconds, null);
        }

        public Step(String name, String method, String path, Map<String, String> headers, String body,
                String expectStatus, String expectText, List<Extract> extracts, Integer thinkMinMs,
                Integer thinkMaxMs, Double goalSeconds) {
            this(name, method, path, headers, body, expectStatus, expectText, extracts, thinkMinMs, thinkMaxMs,
                    goalSeconds, null);
        }

        public Step {
            // URL が空なら、到達確認はしない
            arrival = arrival == null || arrival.url() == null || arrival.url().isBlank() ? null : arrival;
            headers = headers == null ? Map.of() : headers;
            extracts = extracts == null ? List.of() : extracts;
            thinkMinMs = thinkMinMs == null ? 0 : thinkMinMs;
            thinkMaxMs = thinkMaxMs == null ? 0 : thinkMaxMs;
        }
    }

    /**
     * データ到達の確認。ステップが成功したあと、url に expectText が現れるまで問い合わせる。
     * url は対象からのパスか、登録したドメインの URL。
     */
    public record Arrival(String product, String url, String expectText, Map<String, String> headers,
            Integer timeoutSeconds, Double sloSeconds, Double maxLostPercent, Boolean noDuplicates, List<Hop> hops,
            String schemaUrl, String schemaRoot) {
        public Arrival(String product, String url, String expectText, Map<String, String> headers,
                Integer timeoutSeconds, Double sloSeconds, Double maxLostPercent, Boolean noDuplicates) {
            this(product, url, expectText, headers, timeoutSeconds, sloSeconds, maxLostPercent, noDuplicates, null,
                    null, null);
        }

        public Arrival {
            hops = hops == null ? List.of() : hops;
            schemaUrl = schemaUrl == null ? "" : schemaUrl.strip();
            schemaRoot = schemaRoot == null ? "" : schemaRoot.strip();
            expectText = expectText == null ? "" : expectText;
            headers = headers == null ? Map.of() : headers;
            timeoutSeconds = timeoutSeconds == null ? 30 : timeoutSeconds;
            sloSeconds = sloSeconds == null ? 5 : sloSeconds;
            maxLostPercent = maxLostPercent == null ? 0 : maxLostPercent;
            noDuplicates = noDuplicates != null && noDuplicates;
        }
    }

    /** 到着先の手前で通る地点。 */
    public record Hop(String name, String url, String expectText) {
    }

    /** 使う機能の切り替え。dataMesh が false なら、データメッシュ向けの確認を行わず、表示もしない。 */
    /**
     * missPercent はレポートの色分けで、目標の超過がこの割合（%）未満ならオレンジ、以上なら赤。
     * renderGapMillis は、応答の受信から表示の完了までがこの時間以上なら赤文字にする。どちらも合否には使わない。
     * maxUsers は、テストで指定できる最大ユーザー数の上限。null なら起動時の設定（gangi.max-users）。
     */
    public record Features(Boolean dataMesh, Integer missPercent, Integer renderGapMillis, Integer maxUsers) {
        public Features {
            dataMesh = dataMesh == null || dataMesh;
            missPercent = missPercent == null ? 50 : missPercent;
            renderGapMillis = renderGapMillis == null ? 500 : renderGapMillis;
        }
    }

    public record Scenario(String id, String name, String baseUrl, List<Step> steps, String csv,
            String updatedAt) {
    }

    public record RunConfig(String scenarioId, int startUsers, int maxUsers, int minIncrement, int maxIncrement,
            int stepSeconds, long seed, double goalP95Seconds, double maxErrorPercent, int targetUsers,
            boolean autoStop, boolean consent, List<String> targetIds, String mode, Integer precision, Integer repeats,
            Integer cooldownSeconds, Integer soakSeconds, Integer percentile, Integer maxSeconds, List<Mix> mix, Boolean thinking, List<String> watchIds, Integer baselineSeconds, Lag lag, List<String> diskIds, List<String> productIds, Integer settleSeconds, String orderIdVar, Boolean scheduled, Boolean render, List<Lag> lags) {
        /** 定期実行かどうかを付け直した条件。画面からの実行は false にする。 */
        RunConfig startedBySchedule(boolean value) {
            return new RunConfig(scenarioId, startUsers, maxUsers, minIncrement, maxIncrement, stepSeconds, seed, goalP95Seconds, maxErrorPercent, targetUsers, autoStop, consent, targetIds, mode, precision, repeats, cooldownSeconds, soakSeconds, percentile, maxSeconds, mix, thinking, watchIds, baselineSeconds, lag, diskIds, productIds, settleSeconds, orderIdVar, value, render, lags);
        }

        /** データメッシュ向けの確認を外した条件。 */
        RunConfig withoutDataMesh() {
            return new RunConfig(scenarioId, startUsers, maxUsers, minIncrement, maxIncrement, stepSeconds, seed, goalP95Seconds, maxErrorPercent, targetUsers, autoStop, consent, targetIds, mode, precision, repeats, cooldownSeconds, soakSeconds, percentile, maxSeconds, mix, thinking, List.of(), baselineSeconds, null, diskIds, List.of(), settleSeconds, orderIdVar, scheduled, render, List.of());
        }

        public RunConfig {
            scheduled = scheduled != null && scheduled;
            productIds = productIds == null ? List.of() : productIds;
            settleSeconds = settleSeconds == null ? 60 : settleSeconds;
            orderIdVar = orderIdVar == null || orderIdVar.isBlank() ? "orderId" : orderIdVar.strip();
            diskIds = diskIds == null ? List.of() : diskIds;
            watchIds = watchIds == null ? List.of() : watchIds;
            baselineSeconds = baselineSeconds == null ? 30 : baselineSeconds;
            // 以前の条件は lag に1つだけ持っていた。読み込んだら lags にそろえる
            lags = lags != null && !lags.isEmpty() ? lags : lag != null ? List.of(lag) : List.of();
            lags = lags.stream().filter(l -> l != null && l.url() != null && !l.url().isBlank()).toList();
            lag = null;
            mode = mode == null ? "normal" : mode;
            // 限界の測定では画面の描画を測らない（保存した条件や定期実行に残っていても）
            render = render != null && render && !"limit".equals(mode);
            percentile = percentile == null ? 95 : percentile;
            // 0 は完了時間の指定なし
            maxSeconds = maxSeconds == null ? 0 : maxSeconds;
            // 空なら scenarioId の1本だけ
            mix = mix == null ? List.of() : mix;
            // 指定がなければ、シンキング時間を入れる
            thinking = thinking == null || thinking;
            precision = precision == null ? 5 : precision;
            repeats = repeats == null ? 3 : repeats;
            cooldownSeconds = cooldownSeconds == null ? 10 : cooldownSeconds;
            soakSeconds = soakSeconds == null ? 0 : soakSeconds;
            targetIds = targetIds == null ? List.of() : targetIds;
        }
    }

    /** 複数のシナリオを混ぜるときの1本分。weight は実行割合。 */
    public record Mix(String scenarioId, int weight) {
    }

    public record Stage(int users, double seconds, long requests, double rps, double avgMs, double p95Ms,
            double errorPercent, boolean ok, String phase, String over, Double p90Ms, Double displayMs,
            Boolean displayJudged, Long unanswered) {
    }

    /** 追加した項目は、以前に保存したレポートでは null。 */
    public record StepStat(String name, long requests, double avgMs, double p95Ms, double errorPercent, Double minMs,
            Double p50Ms, Double p90Ms, Double p99Ms, Double maxMs, Double rps, Long errors, Double goalSeconds) {
        StepStat withGoal(Double goal) {
            return new StepStat(name, requests, avgMs, p95Ms, errorPercent, minMs, p50Ms, p90Ms, p99Ms, maxMs, rps,
                    errors, goal);
        }

    }

    public record Point(int second, int users, double p95Ms, double rps, double errorPercent, Double avgMs,
            Double p50Ms, Double p99Ms, Double p90Ms, Double pv, Integer connections, Integer waiting, Double receivedMb,
            Double sentMb) {
    }

    /** シナリオごとの結果。runs は最後まで実行したか、失敗で打ち切った回数。weight は指定した割合（%）。 */
    public record ScenarioStat(String name, int weight, long runs, long failed) {
    }

    /** データプロダクトごとの到達の結果。時間はミリ秒。skipped は確認しきれなかった件数。 */
    public record ProductStat(String name, long checked, long arrived, long lost, double lostPercent,
            long duplicates, long skipped, double p50Ms, double p95Ms, double maxMs, double sloSeconds,
            double maxLostPercent, boolean noDuplicates, boolean passed, List<HopStat> hops, Boolean contract, Long validated,
            Long violations, List<String> samples, Integer percentile, Double valueMs) {
        public ProductStat {
            // 到達時間の評価値は、テストで選んだパーセンタイル。以前のレポートは p95
            percentile = percentile == null ? 95 : percentile;
            valueMs = valueMs == null ? p95Ms : valueMs;
            // 以前に保存したレポートには、契約の項目が無い
            contract = contract != null && contract;
            validated = validated == null ? 0L : validated;
            violations = violations == null ? 0L : violations;
            hops = hops == null ? List.of() : hops;
            samples = samples == null ? List.of() : samples;
        }
    }

    /** 地点ごとの時間。segmentP95Ms は直前の地点からの時間。 */
    public record HopStat(String name, long arrived, double p50Ms, double p95Ms, double segmentP95Ms,
            Double valueMs, Double segmentMs) {
        public HopStat {
            valueMs = valueMs == null ? p95Ms : valueMs;
            segmentMs = segmentMs == null ? segmentP95Ms : segmentMs;
        }
    }

    /** コンシューマーラグの取得元。url は Kafka Exporter の /metrics か、Prometheus の問い合わせ URL。 */
    public record Lag(String url, String metric, String group, Long maxLag, Map<String, String> headers, String name) {
        public Lag {
            name = name == null ? "" : name.strip();
            metric = metric == null || metric.isBlank() ? "kafka_consumergroup_lag" : metric.strip();
            group = group == null ? "" : group.strip();
            headers = headers == null ? Map.of() : headers;
        }
    }

    public record LagStat(String group, String topic, long first, long max, long last) {
    }

    public record LagPoint(int second, long total) {
    }

    public record LagResult(List<LagStat> stats, List<LagPoint> points, Long maxLag, boolean passed, String error, String name) {
    }

    /**
     * ディスクの監視先。url は Prometheus（/api/v1/query を付けて問い合わせる）。
     * claim は PVC 名の一部（空なら全部）。authorization は ${secret.名前} で書く。
     */
    public record Disk(String id, String name, String url, String namespace, String claim, String authorization,
            Double maxUsedPercent) {
        public Disk {
            claim = claim == null ? "" : claim.strip();
            authorization = authorization == null ? "" : authorization.strip();
        }
    }

    /**
     * データプロダクトを読む Trino。site が空の接続先は、同じサイトの登録が無いデータプロダクトに使う。
     * tokenUrl があれば client credentials でトークンを取る。clientSecret と authorization は ${secret.名前} で書く。
     */
    public record Trino(String site, String url, String user, String authorization, String tokenUrl, String clientId,
            String clientSecret) {
        public Trino {
            site = site == null ? "" : site.strip();
            url = url == null ? "" : url.strip();
            user = user == null ? "" : user.strip();
            authorization = authorization == null ? "" : authorization.strip();
            tokenUrl = tokenUrl == null ? "" : tokenUrl.strip();
            clientId = clientId == null ? "" : clientId.strip();
            clientSecret = clientSecret == null ? "" : clientSecret.strip();
        }

        /** 保存名。 */
        String key() {
            return site.isEmpty() ? "default" : "site-" + site;
        }
    }

    /**
     * 評価するデータプロダクト。loadEffect は increase（負荷で増える）/ sometimes / none。
     * keyColumns が空なら重複、orderIdColumn が空なら欠落を調べない。
     */
    public record Product(String id, String name, String table, String timeColumn, List<String> keyColumns,
            List<String> columns, String loadEffect, String orderIdColumn, Integer maxDelaySeconds, String site) {
        public Product {
            site = site == null ? "" : site.strip();
            timeColumn = timeColumn == null ? "" : timeColumn;
            keyColumns = keyColumns == null ? List.of() : keyColumns;
            columns = columns == null ? List.of() : columns;
            loadEffect = loadEffect == null ? "increase" : loadEffect;
            orderIdColumn = orderIdColumn == null ? "" : orderIdColumn;
            maxDelaySeconds = maxDelaySeconds == null ? 120 : maxDelaySeconds;
        }
    }

    /** verdict は pass / fail / unknown（評価できない）。調べていない項目は null。 */
    public record ProductCheck(String name, String table, String verdict, Long rows, Long delaySeconds,
            int maxDelaySeconds, Long duplicates, Long sent, Long lost, String note) {
    }

    /** 相手への接続時間。人数が最も少ないときと多いときを比べる。noResponse は応答が無かったリクエスト数。 */
    public record Network(List<String> targets, int lowUsers, Double lowMs, int highUsers, Double highMs, long probes,
            long failures, long noResponse, boolean changed, boolean slow, List<TrendPoint> points) {
    }

    public record TrendPoint(int second, double value) {
    }

    /** level は warn、watch、ok、unknown。minutesToLimit は、いまの傾きが続いた場合の目安。 */
    public record Trend(String target, String unit, double current, Double perMinute, String level, String judgement,
            String evidence, String action, Double limit, Integer minutesToLimit, List<TrendPoint> points) {
    }

    public record VolumeStat(String claim, double firstPercent, double maxPercent, double lastPercent) {
    }

    /** 1秒あたりのバイト数。 */
    public record IoStat(String pod, long readAvg, long readMax, long writeAvg, long writeMax) {
    }

    public record DiskResult(String name, String namespace, List<VolumeStat> volumes, List<IoStat> io,
            Double maxUsedPercent, boolean passed, String error) {
    }

    /** 負荷をかけていないドメインへの影響。時間はミリ秒。 */
    public record WatchStat(String name, String baseUrl, long baselineRequests, double baselineP95Ms,
            double baselineErrorPercent, long loadRequests, double loadP95Ms, double loadErrorPercent,
            List<ProductStat> products, boolean degraded) {
    }

    /** 画面の表示にかかった時間（ミリ秒）。値は中央値。合否には使わない。 */
    public record RenderStep(Integer step, String name, long samples, double responseMs, Double fcpMs, double displayMs,
            Double p90DisplayMs, double p95DisplayMs, double scriptMs, double layoutMs) {
    }

    /** 測り始めたときの人数ごとの表示時間。 */
    public record RenderLevel(int users, long samples, double displayMs, double scriptMs) {
    }

    public record Render(long runs, long failedRuns, List<RenderStep> steps, List<RenderLevel> levels, String error) {
    }

    public record Report(String id, String scenarioName, String baseUrl, String startedAt, int durationSeconds,
            RunConfig config, boolean passed, String stopReason, int comfortableUsers, double peakRps,
            int peakRpsUsers, int breakUsers, double generatorCpuPercent, List<Stage> stages,
            List<StepStat> steps, List<Point> series, Map<String, Long> errors, List<Monitoring.Result> monitors,
            String cause, LimitSearch.Result limit, StepStat total, Map<String, Long> statuses, List<ScenarioStat> scenarios, List<ProductStat> products, List<WatchStat> watches, LagResult lag, List<DiskResult> disks, String title, Long pageViews, List<Trend> trends,
            Network network, List<ProductCheck> productChecks, Render render, List<LagResult> lags) {
        /** 画面で付けた名前。空ならシナリオ名を表示する。 */
        Report withTitle(String name) {
            return new Report(id, scenarioName, baseUrl, startedAt, durationSeconds, config, passed, stopReason,
                    comfortableUsers, peakRps, peakRpsUsers, breakUsers, generatorCpuPercent, stages, steps, series,
                    errors, monitors, cause, limit, total, statuses, scenarios, products, watches, lag, disks, name, pageViews, trends, network, productChecks, render, lags);
        }

        /** 画面の表示時間を足したもの。測らなかったテストは null。 */
        Report withRender(Render value) {
            return new Report(id, scenarioName, baseUrl, startedAt, durationSeconds, config, passed, stopReason,
                    comfortableUsers, peakRps, peakRpsUsers, breakUsers, generatorCpuPercent, stages, steps, series,
                    errors, monitors, cause, limit, total, statuses, scenarios, products, watches, lag, disks, title, pageViews, trends, network, productChecks, value, lags);
        }

        public Report {
            title = title == null ? "" : title.strip();
            trends = trends == null ? List.of() : trends;
            disks = disks == null ? List.of() : disks;
            productChecks = productChecks == null ? List.of() : productChecks;
            watches = watches == null ? List.of() : watches;
            products = products == null ? List.of() : products;
            // 古いレポートには記録がない
            scenarios = scenarios == null ? List.of() : scenarios;
            monitors = monitors == null ? List.of() : monitors;
        }
    }
}
