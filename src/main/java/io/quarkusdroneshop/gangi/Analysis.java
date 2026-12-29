package io.quarkusdroneshop.gangi;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 合否と3つの限界値。段階増加の結果からの粗い値。 */
public final class Analysis {
    private Analysis() {
    }

    /** スパイクテストの区間の名前。 */
    static final String BEFORE = "ふだん";
    static final String SPIKE = "急増";
    static final String AFTER = "戻した後";

    /** 区間を実行して、目標内だった。途中で止めた場合は、無い区間がある。 */
    private static boolean held(List<Model.Stage> stages, String phase) {
        return stages.stream().anyMatch(s -> phase.equals(s.phase()))
                && stages.stream().filter(s -> phase.equals(s.phase())).allMatch(Model.Stage::ok);
    }

    static boolean ok(double responseMs, double errorPercent, Model.RunConfig c) {
        return responseMs <= c.goalP95Seconds() * 1000
                && (errorPercent == 0 || errorPercent < c.maxErrorPercent());
    }

    static Model.Report report(String id, String name, String baseUrl, String startedAt, int duration,
            Model.RunConfig config, String stopReason, double cpu, List<Model.Stage> stages,
            List<Model.StepStat> steps, List<Model.Point> series, Map<String, Long> errors,
            List<Monitoring.Result> monitors, LimitSearch.Result limit, Model.StepStat total, Map<String, Long> statuses,
            List<Model.ScenarioStat> scenarios, List<Model.ProductStat> products,
            List<Model.WatchStat> watches, List<Model.LagResult> lags,
            List<Model.DiskResult> disks,
            long pageViews, List<Model.Trend> trends,
            Model.Network network, List<Model.ProductCheck> productChecks) {
        var sorted = stages.stream().sorted(Comparator.comparingInt(Model.Stage::users)).toList();
        int comfortable = 0;
        for (var s : sorted) {
            if (!s.ok()) {
                // 同じ人数で不合格があれば、その人数は含めない
                if (s.users() == comfortable) {
                    comfortable = sorted.stream().filter(x -> x.users() < s.users())
                            .mapToInt(Model.Stage::users).max().orElse(0);
                }
                break;
            }
            comfortable = s.users();
        }
        var peak = sorted.stream().max(Comparator.comparingDouble(Model.Stage::rps)).orElse(null);
        int breaking = sorted.stream()
                .filter(s -> s.errorPercent() > 0 && s.errorPercent() >= config.maxErrorPercent())
                .mapToInt(Model.Stage::users).findFirst().orElse(0);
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
                && products.stream().allMatch(Model.ProductStat::passed)
                && watches.stream().noneMatch(Model.WatchStat::degraded) && lags.stream().allMatch(Model.LagResult::passed) && disks.stream().allMatch(Model.DiskResult::passed);
        // 不合格の段があるか、人数を増やしても処理件数が伸びなくなった場合を「限界に到達」とする
        int tested = sorted.stream().mapToInt(Model.Stage::users).max().orElse(0);
        boolean limitReached = sorted.stream().anyMatch(s -> !s.ok())
                || (peak != null && peak.users() < tested * 0.8);
        var cause = monitors.isEmpty() ? null : Monitoring.cause(limitReached, monitors);
        // 評価できないものは不合格にしない
        passed = passed && productChecks.stream().noneMatch(p -> p.verdict().equals("fail"));
        return new Model.Report(id, name, baseUrl, startedAt, duration, config, passed, stopReason, comfortable,
                peak == null ? 0 : peak.rps(), peak == null ? 0 : peak.users(), breaking, cpu, stages, steps,
                series, errors, monitors, cause, limit, total, statuses, scenarios, products, watches, null, disks, "", pageViews, trends, network, productChecks, null, lags);
    }
}
