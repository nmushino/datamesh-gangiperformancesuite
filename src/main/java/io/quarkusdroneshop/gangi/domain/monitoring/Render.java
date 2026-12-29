package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;

public record Render(long runs, long failedRuns, List<RenderStep> steps, List<RenderLevel> levels, String error) {
    /** 1つのステップ・1つの負荷レベルで、これより少ない回数の表示時間は参考値にして、判定に使わない。 */
    public static final int MIN_SAMPLES = 20;

    /** percent は 0〜100。小数第2位まで。 */
    public static double percentile(List<Double> values, int percent) {
        var sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        var value = sorted[Math.max(0, (int) Math.ceil(percent / 100.0 * sorted.length) - 1)];
        return Math.round(value * 100) / 100.0;
    }
}
