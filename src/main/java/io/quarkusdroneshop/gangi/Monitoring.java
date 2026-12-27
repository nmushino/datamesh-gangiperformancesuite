package io.quarkusdroneshop.gangi;

import java.util.ArrayList;
import java.util.List;

/** Pod 監視のデータと、限界の原因の見立て。 */
public final class Monitoring {
    private Monitoring() {
    }

    /**
     * kind: Deployment / StatefulSet / label（name はラベルセレクタ）。role: app / db / load / other。
     * metricsPort があれば、Pod の metricsPath（空なら /q/metrics）から Quarkus の指標も読む。
     */
    public record Target(String id, String cluster, String namespace, String kind, String name, String role,
            Integer metricsPort, String metricsPath) {
    }

    /** 上限が無いコンテナがある場合、その Pod の上限は null。 */
    public record Pod(String name, String phase, int restarts, Double cpuMilli, Double memoryMiB,
            Double cpuLimitMilli, Double memoryLimitMiB, QuarkusMetrics.Reading jvm, String jvmError) {
    }

    /** 1回分の値。Avg は Pod の平均、Max は一番高い Pod（上限に対する割合）。 */
    public record Sample(double second, int users, int pods, Double cpuAvg, Double cpuMax, Double memoryAvg,
            Double memoryMax, double cpuMilli, double memoryMiB, Double heapMiB, Double heapPercent,
            Double gcPercent, Double threads, Double serverRps, Double serverMs) {
    }

    public record Result(String id, String name, String role, Double cpuMax, Double memoryMax, int restarts,
            int podsMax, String error, List<Sample> samples) {
    }

    static final double HIGH = 90;
    static final double WARN = 80;
    /** GC の停止が時間のこの割合を超えたら、ヒープ不足を疑う。 */
    static final double GC_HIGH = 10;

    /** 負荷をかける側に余裕が無ければ、測定結果は参考値。 */
    static boolean loadSideBusy(List<Result> results) {
        return results.stream().anyMatch(r -> r.role().equals("load")
                && (at(r.cpuMax(), WARN) || at(r.memoryMax(), HIGH)));
    }

    /** GC の割合の、約10秒の平均の最大。短い間隔の値をそのまま使うと、一度の GC で判定が出てしまう。 */
    static java.util.Optional<Double> sustainedGc(List<Sample> samples) {
        var values = samples.stream().filter(s -> s.gcPercent() != null).toList();
        return values.stream().map(last -> (Double) Stats.round(values.stream()
                .filter(s -> s.second() <= last.second() && s.second() > last.second() - 10)
                .mapToDouble(Sample::gcPercent).average().orElse(0))).max(Double::compare);
    }

    static String cause(boolean limitReached, List<Result> results) {
        var observed = results.stream().filter(r -> !r.role().equals("load") && !r.samples().isEmpty()).toList();
        if (observed.isEmpty()) {
            return "監視対象の値が無いため、原因は判定できません。";
        }
        var found = new ArrayList<String>();
        for (var r : observed) {
            if (at(r.cpuMax(), WARN)) {
                found.add(r.name() + " のCPU不足が" + (at(r.cpuMax(), HIGH) ? "有力" : "疑われます") + "（上限の"
                        + Math.round(r.cpuMax()) + "%）");
            }
            if (at(r.memoryMax(), HIGH)) {
                found.add(r.name() + " のメモリ不足が有力（上限の" + Math.round(r.memoryMax()) + "%）");
            }
            var gc = sustainedGc(r.samples())
                    .orElse(null);
            if (at(gc, GC_HIGH)) {
                found.add(r.name() + " の GC 停止が多く、ヒープ不足が疑われます（時間の" + Math.round(gc) + "%）");
            }
            if (r.restarts() > 0) {
                found.add(r.name() + " がテスト中に" + r.restarts() + "回再起動しました");
            }
        }
        if (!limitReached) {
            return "試した人数では限界に達していません。"
                    + (found.isEmpty() ? "" : "ただし " + String.join("、", found) + "。");
        }
        if (found.isEmpty()) {
            boolean noLimit = observed.stream().anyMatch(r -> r.cpuMax() == null);
            return noLimit ? "CPUの上限が無い Pod があり、割合では判定できません。使用量の推移を確認してください。"
                    : "監視対象のCPUとメモリには余裕があります。DB接続数など、別の原因を確認してください。";
        }
        return String.join("、", found) + "。";
    }

    private static boolean at(Double value, double threshold) {
        return value != null && value >= threshold;
    }
}
