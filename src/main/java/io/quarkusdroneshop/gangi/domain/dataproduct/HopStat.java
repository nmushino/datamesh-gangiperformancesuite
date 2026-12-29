package io.quarkusdroneshop.gangi.domain.dataproduct;

/** 地点ごとの時間。segmentP95Ms は直前の地点からの時間。 */
public record HopStat(String name, long arrived, double p50Ms, double p95Ms, double segmentP95Ms,
        Double valueMs, Double segmentMs) {
    public HopStat {
        valueMs = valueMs == null ? p95Ms : valueMs;
        segmentMs = segmentMs == null ? segmentP95Ms : segmentMs;
    }
}
