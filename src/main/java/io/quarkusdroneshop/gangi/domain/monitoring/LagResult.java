package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;

public record LagResult(List<LagStat> stats, List<LagPoint> points, Long maxLag, boolean passed, String error,
        String name) {
}
