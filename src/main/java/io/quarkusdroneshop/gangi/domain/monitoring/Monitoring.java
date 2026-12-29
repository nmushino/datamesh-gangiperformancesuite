package io.quarkusdroneshop.gangi.domain.monitoring;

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
            Double gcPercent, Double threads, Double serverRps, Double serverMs, Double dbActive, Double dbAwaiting,
            Double dbWaitMs) {
    }

    public record Result(String id, String name, String role, Double cpuMax, Double memoryMax, int restarts,
            int podsMax, String error, List<Sample> samples) {
    }

    static final double HIGH = 90;
    static final double WARN = 80;
    /** GC の停止が時間のこの割合を超えたら、ヒープ不足を疑う。 */
    static final double GC_HIGH = 10;

    /** DB の接続を取り出すのに平均でこの時間以上かかったら、接続プールの不足を疑う。 */
    static final double DB_WAIT_HIGH_MS = 50;

    /** 負荷をかける側に余裕が無ければ、測定結果は参考値。 */
    public static boolean loadSideBusy(List<Result> results) {
        return results.stream().anyMatch(r -> r.role().equals("load")
                && (at(r.cpuMax(), WARN) || at(r.memoryMax(), HIGH)));
    }

    public static String cause(boolean limitReached, List<Result> results) {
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
            var gc = r.samples().stream().map(Sample::gcPercent).filter(v -> v != null).max(Double::compare)
                    .orElse(null);
            if (at(gc, GC_HIGH)) {
                found.add(r.name() + " の GC 停止が多く、ヒープ不足が疑われます（時間の" + Math.round(gc) + "%）");
            }
            var dbWait = peak(r, Sample::dbWaitMs);
            var dbWaiting = peak(r, Sample::dbAwaiting);
            // 取り出しが1件も終わらないほど詰まっている場合は、時間が出ないので待ちの件数で見る
            if (at(dbWait, DB_WAIT_HIGH_MS) || (dbWait == null && dbWaiting != null && dbWaiting > 0)) {
                found.add(r.name() + " の DB 接続が足りない可能性があります（"
                        + (dbWait == null ? "待ちは最大" + Math.round(dbWaiting) + "件"
                                : "接続の取得に最大" + Math.round(dbWait) + "ms") + "）");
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
                    : observed.stream().anyMatch(r -> peak(r, Sample::dbActive) != null)
                            ? "監視対象のCPU、メモリ、DB接続には余裕があります。DB の処理や外部の呼び出しなど、別の原因を確認してください。"
                            : "監視対象のCPUとメモリには余裕があります。DB接続数など、別の原因を確認してください。";
        }
        return String.join("、", found) + "。";
    }

    private static Double peak(Result r, java.util.function.Function<Sample, Double> value) {
        return r.samples().stream().map(value).filter(v -> v != null).max(Double::compare).orElse(null);
    }

    private static boolean at(Double value, double threshold) {
        return value != null && value >= threshold;
    }
}
