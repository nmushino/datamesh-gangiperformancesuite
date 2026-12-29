package io.quarkusdroneshop.gangi.domain.load;

/** 追加した項目は、以前に保存したレポートでは null。 */
public record StepStat(String name, long requests, double avgMs, double p95Ms, double errorPercent, Double minMs,
        Double p50Ms, Double p90Ms, Double p99Ms, Double maxMs, Double rps, Long errors, Double goalSeconds) {
    public StepStat withGoal(Double goal) {
        return new StepStat(name, requests, avgMs, p95Ms, errorPercent, minMs, p50Ms, p90Ms, p99Ms, maxMs, rps,
                errors, goal);
    }

}
