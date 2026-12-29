package io.quarkusdroneshop.gangi.domain.report;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.load.Segment;
import io.quarkusdroneshop.gangi.domain.load.Stage;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.Render;
import io.quarkusdroneshop.gangi.domain.scenario.Step;

/** 区間ごとの合否の判定。表示時間（ステップ番号ごとの値）は、測らないテストでは空を渡す。 */
public final class Judge {
    private final List<Step> steps;
    private final List<String> stepNames;
    private final RunConfig config;

    public Judge(List<Step> steps, List<String> stepNames, RunConfig config) {
        this.steps = steps;
        this.stepNames = stepNames;
        this.config = config;
    }

    /** ステップに目標が無ければ、全体の目標を使う。 */
    public double goal(int step) {
        var own = steps.get(step).goalSeconds();
        return own == null || own <= 0 ? config.goalP95Seconds() : own;
    }

    public boolean stepGoals() {
        return steps.stream().anyMatch(s -> s.goalSeconds() != null && s.goalSeconds() > 0);
    }

    public boolean passes(Segment segment, Map<Integer, List<Double>> displayed) {
        double error = segment.stats().errorPercent();
        var display = enough(displayed);
        if (!stepGoals() && display.isEmpty()) {
            return Analysis.ok(judged(segment.stats()), error, config);
        }
        return slow(segment, display).isEmpty() && (error == 0 || error < config.maxErrorPercent());
    }

    /** 区間の結果。countDone なら、件/秒を区間内に返った件数で出す（通常テスト）。 */
    public Stage stage(Segment s, Map<Integer, List<Double>> displayed, boolean countDone) {
        var seconds = Math.max(0.001, s.seconds());
        var stats = s.stats();
        double error = stats.errorPercent();
        // 返っていない分は成否が分からないので、エラー率は返った分で出す
        long unanswered = s.unanswered();
        long answered = stats.requests() - unanswered;
        if (unanswered > 0 && answered > 0) {
            error = Stats.round(error * stats.requests() / answered);
        }
        var shown = displayed.values().stream().flatMap(List::stream).toList();
        return new Stage(s.users(), Stats.round(seconds), stats.requests(),
                Stats.round((countDone ? s.done() : stats.requests()) / seconds), stats.avgMs(), stats.p95Ms(), error,
                passes(s, displayed), s.phase(), String.join("、", over(s, displayed)), stats.percentileMs(90),
                shown.isEmpty() ? null : Render.percentile(shown, config.percentile()),
                !enough(displayed).isEmpty(), unanswered > 0 ? unanswered : null);
    }

    /** 合否に使う応答時間（p90 か p95）。 */
    private double judged(Stats stats) {
        return stats.percentileMs(config.percentile());
    }

    /** 判定に使える回数を測れたステップの表示時間。 */
    private static Map<Integer, List<Double>> enough(Map<Integer, List<Double>> displayed) {
        var enough = new HashMap<>(displayed);
        enough.values().removeIf(v -> v.size() < Render.MIN_SAMPLES);
        return enough;
    }

    /** 目標を超えたステップ番号。表示時間を十分に測れたステップは表示時間、それ以外は応答時間で比べる。 */
    private List<Integer> slow(Segment segment, Map<Integer, List<Double>> display) {
        var slow = new ArrayList<Integer>();
        for (var e : segment.byStep().entrySet()) {
            var shown = display.get(e.getKey());
            double value = shown == null ? judged(e.getValue()) : Render.percentile(shown, config.percentile());
            if (value > goal(e.getKey()) * 1000) {
                slow.add(e.getKey());
            }
        }
        return slow;
    }

    /** ステップ別に判定する場合に、目標を超えたステップ名。 */
    private List<String> over(Segment segment, Map<Integer, List<Double>> displayed) {
        var display = enough(displayed);
        if (!stepGoals() && display.isEmpty()) {
            return List.of();
        }
        return slow(segment, display).stream().map(stepNames::get).toList();
    }
}
