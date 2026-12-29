package io.quarkusdroneshop.gangi.domain.report;

import java.util.ArrayList;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.load.Point;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;

/** 長時間の試験でも、画面とレポートが重くならないように点を間引く。 */
public final class Thinning {
    public static final int LIMIT = 3600;

    private Thinning() {
    }

    /** 区間ごとにまとめる。山が消えないように、p90、p95、p99 は区間の最大を残す。 */
    public static List<Point> series(List<Point> points) {
        var all = List.copyOf(points);
        if (all.size() <= LIMIT) {
            return all;
        }
        int size = (all.size() + LIMIT - 1) / LIMIT;
        var out = new ArrayList<Point>();
        for (int from = 0; from < all.size(); from += size) {
            var part = all.subList(from, Math.min(all.size(), from + size));
            double requests = part.stream().mapToDouble(Point::rps).sum();
            double failed = part.stream().mapToDouble(p -> p.rps() * p.errorPercent()).sum();
            out.add(new Point(part.getLast().second(),
                    part.stream().mapToInt(Point::users).max().orElse(0),
                    part.stream().mapToDouble(Point::p95Ms).max().orElse(0),
                    Stats.round(requests / part.size()), requests == 0 ? 0 : Stats.round(failed / requests),
                    Stats.round(part.stream().mapToDouble(p -> p.avgMs() * p.rps()).sum() / Math.max(requests, 1e-9)),
                    Stats.round(part.stream().mapToDouble(Point::p50Ms).average().orElse(0)),
                    part.stream().mapToDouble(Point::p99Ms).max().orElse(0),
                    part.stream().mapToDouble(Point::p90Ms).max().orElse(0),
                    part.stream().anyMatch(p -> p.pv() == null) ? null
                            : Stats.round(part.stream().mapToDouble(Point::pv).average().orElse(0)),
                    peak(part, Point::connections), peak(part, Point::waiting),
                    mean(part, Point::receivedMb), mean(part, Point::sentMb)));
        }
        return out;
    }

    private static Integer peak(List<Point> part, java.util.function.Function<Point, Integer> value) {
        return part.stream().map(value).filter(v -> v != null).max(Integer::compare).orElse(null);
    }

    private static Double mean(List<Point> part, java.util.function.Function<Point, Double> value) {
        var found = part.stream().map(value).filter(v -> v != null).mapToDouble(Double::doubleValue).average();
        return found.isPresent() ? Stats.round(found.getAsDouble()) : null;
    }

    /** 監視の値は等間隔に選ぶ（最大値は間引く前に求めてある）。 */
    public static List<Monitoring.Result> monitors(List<Monitoring.Result> results) {
        return results.stream().map(r -> {
            if (r.samples().size() <= LIMIT) {
                return r;
            }
            int size = (r.samples().size() + LIMIT - 1) / LIMIT;
            var samples = new ArrayList<Monitoring.Sample>();
            for (int i = 0; i < r.samples().size(); i += size) {
                samples.add(r.samples().get(i));
            }
            return new Monitoring.Result(r.id(), r.name(), r.role(), r.cpuMax(), r.memoryMax(), r.restarts(),
                    r.podsMax(), r.error(), samples);
        }).toList();
    }
}
