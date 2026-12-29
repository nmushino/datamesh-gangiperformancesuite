package io.quarkusdroneshop.gangi.domain.report;

import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.load.StepStat;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;

/** 過去の似たレポートを選び、今回の値がこれまでの傾向から外れているかを計算する。 */
public final class History {
    /** 傾向を判断するのに必要な、条件が同じ過去の回数。 */
    static final int MIN_RUNS = 3;
    private static final int LIMIT = 10;
    private static final double SIMILAR_STEPS = 0.7;

    /** match は same（条件も同じ）、conditions（同じシナリオで条件が違う）、similar（似た別のシナリオ）。 */
    record Run(String id, String startedAt, String name, String match, List<String> differs, boolean passed,
            double comfortableUsers, Double responseMs, Double errorPercent, double peakRps, Double cpuMax,
            Double memoryMax) {
    }

    /** 条件が同じ過去の回と比べた値。judgement は worse、better、within、unknown。 */
    record Metric(String key, Double current, Double median, Double min, Double max, String judgement,
            boolean worsening) {
    }

    public record Result(int percentile, int comparable, List<Run> runs, List<Metric> metrics) {
    }

    /** 比べるのに使う、過去のレポート1件分の項目。レポート全体（推移など）は持たない。 */
    public record Past(String id, String startedAt, String name, RunConfig config, String baseUrl, boolean passed,
            double comfortableUsers, StepStat total, double peakRps, Double cpuMax, Double memoryMax,
            Set<String> steps) {
    }

    private History() {
    }

    public static Past past(Report r) {
        return new Past(r.id(), r.startedAt(), r.title() == null || r.title().isBlank() ? r.scenarioName() : r.title(),
                r.config(), r.baseUrl(), r.passed(), r.comfortableUsers(), r.total(), r.peakRps(),
                peak(r, Monitoring.Result::cpuMax), peak(r, Monitoring.Result::memoryMax), steps(r));
    }

    public static Result of(Report current, List<Report> all) {
        return from(current, all.stream().map(History::past).toList());
    }

    public static Result from(Report report, List<Past> all) {
        var current = past(report);
        int percentile = current.config().percentile() == 90 ? 90 : 95;
        var found = all.stream()
                .filter(r -> r.startedAt().compareTo(current.startedAt()) < 0 && match(current, r) != null)
                .sorted(Comparator.<Past>comparingInt(r -> List.of("same", "conditions", "similar")
                        .indexOf(match(current, r))).thenComparing(Past::startedAt, Comparator.reverseOrder()))
                .limit(LIMIT).sorted(Comparator.comparing(Past::startedAt).reversed()).toList();
        var runs = found.stream().map(r -> run(r, match(current, r), differs(current, r), percentile)).toList();
        var same = runs.stream().filter(r -> r.match().equals("same")).toList();
        var now = run(current, "same", List.of(), percentile);
        var metrics = new ArrayList<Metric>();
        metrics.add(metric("comfortableUsers", now, same, Run::comfortableUsers, true, 0));
        metrics.add(metric("responseMs", now, same, Run::responseMs, false, 0));
        metrics.add(metric("errorPercent", now, same, Run::errorPercent, false, 0.5));
        metrics.add(metric("peakRps", now, same, Run::peakRps, true, 0));
        metrics.add(metric("cpuMax", now, same, Run::cpuMax, false, 0));
        metrics.add(metric("memoryMax", now, same, Run::memoryMax, false, 0));
        metrics.removeIf(m -> m.current() == null);
        return new Result(percentile, same.size(), runs, metrics);
    }

    /** 中央値から 10%（points を指定したものはその差）を超え、過去の範囲の外なら、悪化か改善。 */
    private static Metric metric(String key, Run now, List<Run> past, Function<Run, Double> value,
            boolean higherIsBetter,
            double points) {
        var current = value.apply(now);
        var values = past.stream().map(value).filter(Objects::nonNull).toList();
        if (current == null || values.size() < MIN_RUNS) {
            return new Metric(key, current, null, null, null, "unknown", false);
        }
        var sorted = values.stream().sorted().toList();
        int n = sorted.size();
        double median = n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
        double min = sorted.get(0);
        double max = sorted.get(n - 1);
        double threshold = points > 0 ? points : Math.abs(median) * 0.1;
        boolean far = Math.abs(current - median) > threshold;
        var judgement = far && (higherIsBetter ? current < min : current > max) ? "worse"
                : far && (higherIsBetter ? current > max : current < min) ? "better" : "within";
        // 過去の新しい2回と今回が、続けて悪くなっている（past は新しい順）
        double sign = higherIsBetter ? -1 : 1;
        boolean worsening = sign * (current - values.get(0)) > 0 && sign * (values.get(0) - values.get(1)) > 0
                && sign * (current - values.get(1)) > threshold;
        return new Metric(key, current, Stats.round(median), min, max, judgement, worsening);
    }

    private static Run run(Past r, String match, List<String> differs, int percentile) {
        var total = r.total();
        Double response = total == null ? null : percentile == 90 ? total.p90Ms() : (Double) total.p95Ms();
        return new Run(r.id(), r.startedAt(), r.name(), match, differs, r.passed(), r.comfortableUsers(), response,
                total == null ? null : total.errorPercent(), r.peakRps(), r.cpuMax(), r.memoryMax());
    }

    private static Double peak(Report r, Function<Monitoring.Result, Double> value) {
        return r.monitors() == null ? null
                : r.monitors().stream().filter(m -> !"load".equals(m.role())).map(value).filter(Objects::nonNull)
                        .max(Double::compare).orElse(null);
    }

    private static String match(Past current, Past past) {
        if (past.config().scenarioId().equals(current.config().scenarioId())) {
            return differs(current, past).isEmpty() ? "same" : "conditions";
        }
        return host(past.baseUrl()).equals(host(current.baseUrl())) && overlap(current, past) >= SIMILAR_STEPS
                ? "similar" : null;
    }

    private static List<String> differs(Past current, Past past) {
        var a = current.config();
        var b = past.config();
        var out = new ArrayList<String>();
        if (!a.mode().equals(b.mode())) {
            out.add("テストの種類");
        }
        if (a.startUsers() != b.startUsers() || a.maxUsers() != b.maxUsers()) {
            out.add("人数");
        }
        if (a.stepSeconds() != b.stepSeconds()) {
            out.add("1段の時間");
        }
        if (a.goalP95Seconds() != b.goalP95Seconds() || !a.percentile().equals(b.percentile())) {
            out.add("目標");
        }
        if (!a.thinking().equals(b.thinking())) {
            out.add("シンキング時間");
        }
        if (!a.mix().equals(b.mix())) {
            out.add("シナリオの混合");
        }
        if (!current.baseUrl().equals(past.baseUrl())) {
            out.add("対象URL");
        }
        return out;
    }

    private static String host(String url) {
        try {
            return String.valueOf(URI.create(url).getHost());
        } catch (IllegalArgumentException e) {
            return url;
        }
    }

    /** ステップ（メソッドとパス）が一致する割合。番号とクエリは比べない。 */
    private static double overlap(Past a, Past b) {
        var x = a.steps();
        var y = b.steps();
        var both = new HashSet<>(x);
        both.retainAll(y);
        var either = new HashSet<>(x);
        either.addAll(y);
        return either.isEmpty() ? 0 : (double) both.size() / either.size();
    }

    private static Set<String> steps(Report r) {
        var out = new HashSet<String>();
        r.steps().forEach(s -> out.add(s.name().replaceFirst("^\\d+ ", "").replaceFirst("\\?.*$", "")));
        return out;
    }
}
