package io.quarkusdroneshop.gangi.domain.dataproduct;

import java.util.List;

/** データプロダクトごとの到達の結果。時間はミリ秒。skipped は確認しきれなかった件数。 */
public record ProductStat(String name, long checked, long arrived, long lost, double lostPercent,
        long duplicates, long skipped, double p50Ms, double p95Ms, double maxMs, double sloSeconds,
        double maxLostPercent, boolean noDuplicates, boolean passed, List<HopStat> hops, Boolean contract,
        Long validated,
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
