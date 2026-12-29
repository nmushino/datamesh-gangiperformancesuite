package io.quarkusdroneshop.gangi.domain.report;

import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductCheck;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductStat;
import io.quarkusdroneshop.gangi.domain.load.LimitSearch;
import io.quarkusdroneshop.gangi.domain.load.Point;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.load.ScenarioStat;
import io.quarkusdroneshop.gangi.domain.load.Stage;
import io.quarkusdroneshop.gangi.domain.load.StepStat;
import io.quarkusdroneshop.gangi.domain.monitoring.DiskResult;
import io.quarkusdroneshop.gangi.domain.monitoring.LagResult;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.domain.monitoring.Network;
import io.quarkusdroneshop.gangi.domain.monitoring.Render;
import io.quarkusdroneshop.gangi.domain.monitoring.Trend;
import io.quarkusdroneshop.gangi.domain.monitoring.WatchStat;

public record Report(String id, String scenarioName, String baseUrl, String startedAt, int durationSeconds,
        RunConfig config, boolean passed, String stopReason, int comfortableUsers, double peakRps,
        int peakRpsUsers, int breakUsers, double generatorCpuPercent, List<Stage> stages,
        List<StepStat> steps, List<Point> series, Map<String, Long> errors, List<Monitoring.Result> monitors,
        String cause, LimitSearch.Result limit, StepStat total, Map<String, Long> statuses,
        List<ScenarioStat> scenarios, List<ProductStat> products, List<WatchStat> watches, LagResult lag,
        List<DiskResult> disks, String title, Long pageViews, List<Trend> trends,
        Network network, List<ProductCheck> productChecks, Render render, List<LagResult> lags) {
    /** 画面で付けた名前。空ならシナリオ名を表示する。 */
    public Report withTitle(String name) {
        return new Report(id, scenarioName, baseUrl, startedAt, durationSeconds, config, passed, stopReason,
                comfortableUsers, peakRps, peakRpsUsers, breakUsers, generatorCpuPercent, stages, steps, series,
                errors, monitors, cause, limit, total, statuses, scenarios, products, watches, lag, disks, name,
                pageViews, trends, network, productChecks, render, lags);
    }

    /** 画面の表示時間を足したもの。測らなかったテストは null。 */
    public Report withRender(Render value) {
        return new Report(id, scenarioName, baseUrl, startedAt, durationSeconds, config, passed, stopReason,
                comfortableUsers, peakRps, peakRpsUsers, breakUsers, generatorCpuPercent, stages, steps, series,
                errors, monitors, cause, limit, total, statuses, scenarios, products, watches, lag, disks, title,
                pageViews, trends, network, productChecks, value, lags);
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
