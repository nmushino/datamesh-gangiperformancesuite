package io.quarkusdroneshop.gangi.domain.load;

public record Stage(int users, double seconds, long requests, double rps, double avgMs, double p95Ms,
        double errorPercent, boolean ok, String phase, String over, Double p90Ms, Double displayMs,
        Boolean displayJudged, Long unanswered) {
}
