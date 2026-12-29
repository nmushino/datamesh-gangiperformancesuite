package io.quarkusdroneshop.gangi.domain.report;

import java.util.Comparator;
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
import io.quarkusdroneshop.gangi.domain.monitoring.Trend;
import io.quarkusdroneshop.gangi.domain.monitoring.WatchStat;

/** 合否と3つの限界値。段階増加の結果からの粗い値。 */
public final class Analysis {
    private Analysis() {
    }

    /** スパイクテストの区間の名前。 */
    public static final String BEFORE = "ふだん";
    public static final String SPIKE = "急増";
    public static final String AFTER = "戻した後";

    /** 区間を実行して、目標内だった。途中で止めた場合は、無い区間がある。 */
    private static boolean held(List<Stage> stages, String phase) {
        return stages.stream().anyMatch(s -> phase.equals(s.phase()))
                && stages.stream().filter(s -> phase.equals(s.phase())).allMatch(Stage::ok);
    }

    public static boolean ok(double responseMs, double errorPercent, RunConfig c) {
        return responseMs <= c.goalP95Seconds() * 1000
                && (errorPercent == 0 || errorPercent < c.maxErrorPercent());
    }

    public static Report report(String id, String name, String baseUrl, String startedAt, int duration,
            RunConfig config, String stopReason, double cpu, List<Stage> stages,
            List<StepStat> steps, List<Point> series, Map<String, Long> errors,
            List<Monitoring.Result> monitors, LimitSearch.Result limit, StepStat total, Map<String, Long> statuses,
            List<ScenarioStat> scenarios, List<ProductStat> products,
            List<WatchStat> watches, List<LagResult> lags,
            List<DiskResult> disks,
            long pageViews, List<Trend> trends,
            Network network, List<ProductCheck> productChecks) {
        var sorted = stages.stream().sorted(Comparator.comparingInt(Stage::users)).toList();
        int comfortable = 0;
        for (var s : sorted) {
            if (!s.ok()) {
                // 同じ人数で不合格があれば、その人数は含めない
                if (s.users() == comfortable) {
                    comfortable = sorted.stream().filter(x -> x.users() < s.users())
                            .mapToInt(Stage::users).max().orElse(0);
                }
                break;
            }
            comfortable = s.users();
        }
        var peak = sorted.stream().max(Comparator.comparingDouble(Stage::rps)).orElse(null);
        int breaking = sorted.stream()
                .filter(s -> s.errorPercent() > 0 && s.errorPercent() >= config.maxErrorPercent())
                .mapToInt(Stage::users).findFirst().orElse(0);
        if (limit != null) {
            // 限界探索では同じ付近を何度も測るので、探索の結果をそのまま使う
            comfortable = limit.limit();
        }
        boolean spike = config.mode().equals("spike");
        if (spike) {
            // 急増に耐えて、戻した後も目標内なら、急増の人数まで使える
            boolean calm = held(stages, BEFORE) && held(stages, AFTER);
            comfortable = calm && held(stages, SPIKE) ? config.maxUsers() : calm ? config.startUsers() : 0;
        }
        // データ到達の SLO を満たさないプロダクトがあれば、不合格
        boolean passed = comfortable >= (spike ? config.maxUsers() : config.targetUsers()) && comfortable > 0
                && products.stream().allMatch(ProductStat::passed)
                && watches.stream().noneMatch(WatchStat::degraded) && lags.stream().allMatch(LagResult::passed)
                        && disks.stream().allMatch(DiskResult::passed);
        // 不合格の段があるか、人数を増やしても処理件数が伸びなくなった場合を「限界に到達」とする
        int tested = sorted.stream().mapToInt(Stage::users).max().orElse(0);
        boolean limitReached = sorted.stream().anyMatch(s -> !s.ok())
                || (peak != null && peak.users() < tested * 0.8);
        var cause = monitors.isEmpty() ? null : Monitoring.cause(limitReached, monitors);
        // 評価できないものは不合格にしない
        passed = passed && productChecks.stream().noneMatch(p -> p.verdict().equals("fail"));
        return new Report(id, name, baseUrl, startedAt, duration, config, passed, stopReason, comfortable,
                peak == null ? 0 : peak.rps(), peak == null ? 0 : peak.users(), breaking, cpu, stages, steps,
                series, errors, monitors, cause, limit, total, statuses, scenarios, products, watches, null, disks, "",
                pageViews, trends, network, productChecks, null, lags);
    }
}
