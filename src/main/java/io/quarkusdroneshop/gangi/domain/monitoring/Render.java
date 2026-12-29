package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;

public record Render(long runs, long failedRuns, List<RenderStep> steps, List<RenderLevel> levels, String error) {
}
