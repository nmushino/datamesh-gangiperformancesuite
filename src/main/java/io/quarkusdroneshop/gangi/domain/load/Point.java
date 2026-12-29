package io.quarkusdroneshop.gangi.domain.load;

public record Point(int second, int users, double p95Ms, double rps, double errorPercent, Double avgMs,
        Double p50Ms, Double p99Ms, Double p90Ms, Double pv, Integer connections, Integer waiting, Double receivedMb,
        Double sentMb) {
}
