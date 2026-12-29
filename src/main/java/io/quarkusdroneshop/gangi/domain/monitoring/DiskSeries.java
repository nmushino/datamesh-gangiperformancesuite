package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;
import java.util.Map;

/** 監視で集めたディスクの推移。limit は使用率の上限（指定がなければ null）。 */
public record DiskSeries(String label, Double limit, Map<String, List<TrendPoint>> volumes, List<TrendPoint> writes) {
}
