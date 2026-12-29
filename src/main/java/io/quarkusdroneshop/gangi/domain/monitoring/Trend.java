package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;

/** level は warn、watch、ok、unknown。minutesToLimit は、いまの傾きが続いた場合の目安。 */
public record Trend(String target, String unit, double current, Double perMinute, String level, String judgement,
        String evidence, String action, Double limit, Integer minutesToLimit, List<TrendPoint> points) {
}
