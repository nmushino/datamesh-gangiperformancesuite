package io.quarkusdroneshop.gangi.domain.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import io.quarkusdroneshop.gangi.domain.load.Point;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.DiskSeries;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.domain.monitoring.Trend;
import io.quarkusdroneshop.gangi.domain.monitoring.TrendPoint;

/** 監視の値の推移から、増えているか、いつ上限に届くか、負荷の人数に連動しているかを判断する。 */
public final class Trends {
    /** これより短い測定や少ない点では、判断しない。 */
    static final int MIN_POINTS = 6;
    static final int MIN_SECONDS = 60;
    static final double PVC_LIMIT = 80;
    static final double MEMORY_LIMIT = 90;
    private static final int KEEP = 200;

    private Trends() {
    }

    public static List<Trend> of(List<DiskSeries> disks, List<Monitoring.Result> monitors, List<Point> series) {
        var out = new ArrayList<Trend>();
        for (var d : disks) {
            d.volumes().forEach((claim, points) -> out.add(
                    capacity("PVC使用率 " + claim, points, d.limit() == null ? PVC_LIMIT : d.limit(), series)));
            var writes = d.writes();
            if (!writes.isEmpty()) {
                out.add(load("ディスク書き込み " + d.label(), "MiB/秒", writes, series));
            }
        }
        for (var m : monitors) {
            var points = new ArrayList<TrendPoint>();
            for (var s : m.samples()) {
                // ヒープと GC だけを読んだ回は、メモリが前と同じ値なので除く
                if (s.memoryAvg() != null && (points.isEmpty() || (int) s.second() - points.getLast().second() >= 9
                        || points.getLast().value() != s.memoryAvg())) {
                    points.add(new TrendPoint((int) s.second(), s.memoryAvg()));
                }
            }
            if (!points.isEmpty() && !m.role().equals("load")) {
                out.add(memory("メモリ " + m.name(), points, series));
            }
        }
        return out;
    }

    /** 使い切ると困るもの（PVC）。上限に届くまでの時間を出す。 */
    public static Trend capacity(String target, List<TrendPoint> points, double limit, List<Point> series) {
        if (tooShort(points)) {
            return unknown(target, "%", points, limit);
        }
        double current = points.getLast().value();
        double perMinute = recentSlope(points);
        if (current >= limit) {
            return trend(target, "%", current, perMinute, "warn", "上限を超過", "現在 " + num(current) + "%（上限 " + num(limit)
                    + "%）",
                    "容量の拡張か古いデータの削除", limit, 0, points);
        }
        if (perMinute > 0.05 && halfDifference(points) > 0) {
            int minutes = (int) Math.ceil((limit - current) / perMinute);
            boolean soon = minutes <= 24 * 60;
            return trend(target, "%", current, perMinute, soon ? "warn" : "watch", "増加",
                    "直近の傾き +" + num(perMinute) + "%/分が続くと、約" + duration(minutes) + "で" + num(limit) + "%",
                    soon ? "容量の拡張か古いデータの削除" : "長い試験で増え方を確かめる", limit, minutes, points);
        }
        return trend(target, "%", current, perMinute, "ok", "横ばい", "直近の傾き " + num(perMinute) + "%/分", "対応不要",
                limit, null, points);
    }

    /** 負荷で決まる量（書き込みなど）。人数に連動するかを見る。 */
    public static Trend load(String target, String unit, List<TrendPoint> points, List<Point> series) {
        if (tooShort(points)) {
            return unknown(target, unit, points, null);
        }
        double current = points.getLast().value();
        var fit = withUsers(points, series);
        if (fit != null && fit[0] >= 0.7) {
            return trend(target, unit, current, recentSlope(points), "watch", "人数に比例",
                    "人数との相関 " + num(fit[0]) + "、10人あたり +" + num(fit[1] * 10) + unit, "目標の人数での量を見積もる", null,
                    null, points);
        }
        return trend(target, unit, current, recentSlope(points), "ok", "人数との連動は弱い",
                fit == null ? "人数が変わらないため、相関は出せません" : "人数との相関 " + num(fit[0]), "対応不要", null, null,
                points);
    }

    /** メモリ（上限比）。人数と関係なく増え続けるものを見つける。 */
    public static Trend memory(String target, List<TrendPoint> points, List<Point> series) {
        if (tooShort(points)) {
            return unknown(target, "%", points, MEMORY_LIMIT);
        }
        double current = points.getLast().value();
        double perMinute = recentSlope(points);
        double difference = halfDifference(points);
        if (current >= MEMORY_LIMIT) {
            return trend(target, "%", current, perMinute, "warn", "上限に近い", "現在 " + num(current) + "%",
                    "上限の引き上げか使用量の調査", MEMORY_LIMIT, 0, points);
        }
        var fit = withUsers(points, series);
        if (difference > 3 && fit != null && fit[0] >= 0.7) {
            return trend(target, "%", current, perMinute, "watch", "人数に比例", "人数との相関 " + num(fit[0]),
                    "人数を固定した長い試験で、増え続けないかを確かめる", MEMORY_LIMIT, null, points);
        }
        if (difference > 3 && perMinute > 0.05) {
            int minutes = (int) Math.ceil((MEMORY_LIMIT - current) / perMinute);
            return trend(target, "%", current, perMinute, "warn", "増え続けている",
                    "前半より後半が " + num(difference) + " ポイント高く、約" + duration(minutes) + "で" + num(MEMORY_LIMIT) + "%",
                    "メモリの解放漏れを調べる", MEMORY_LIMIT, minutes, points);
        }
        return trend(target, "%", current, perMinute, "ok", "横ばい", "前半と後半の差 " + num(difference) + " ポイント",
                "対応不要", MEMORY_LIMIT, null, points);
    }

    private static boolean tooShort(List<TrendPoint> p) {
        return p.size() < MIN_POINTS || p.getLast().second() - p.getFirst().second() < MIN_SECONDS;
    }

    private static Trend unknown(String target, String unit, List<TrendPoint> points, Double limit) {
        return trend(target, unit, points.isEmpty() ? 0 : points.getLast().value(), null, "unknown", "判定できない",
                "測定が短いか、値の数が足りません（" + MIN_SECONDS + "秒以上、" + MIN_POINTS + "点以上が必要）", "同じ人数で長く流す", limit, null,
                points);
    }

    private static Trend trend(String target, String unit, double current, Double perMinute, String level,
            String judgement, String evidence, String action, Double limit, Integer minutes,
            List<TrendPoint> points) {
        int step = Math.max(1, (points.size() + KEEP - 1) / KEEP);
        var kept = new ArrayList<TrendPoint>();
        for (int i = 0; i < points.size(); i++) {
            if (i % step == 0 || i == points.size() - 1) {
                kept.add(points.get(i));
            }
        }
        return new Trend(target, unit, Stats.round(current),
                perMinute == null ? null : Stats.round(perMinute), level, judgement, evidence, action, limit, minutes,
                kept);
    }

    /** 後半の点の傾き（1分あたり）。始めの準備の影響を受けにくくする。 */
    private static double recentSlope(List<TrendPoint> points) {
        var recent = points.subList(Math.max(0, points.size() - Math.max(MIN_POINTS, points.size() / 2)),
                points.size());
        double[] fit = fit(recent.stream().mapToDouble(p -> p.second() / 60.0).toArray(),
                recent.stream().mapToDouble(TrendPoint::value).toArray());
        return fit == null ? 0 : fit[1];
    }

    private static double halfDifference(List<TrendPoint> p) {
        int half = p.size() / 2;
        return p.subList(half, p.size()).stream().mapToDouble(TrendPoint::value).average().orElse(0)
                - p.subList(0, half).stream().mapToDouble(TrendPoint::value).average().orElse(0);
    }

    /** 同じ時刻の仮想ユーザー数との {相関, 1人あたりの増え方}。人数が一定なら null。 */
    private static double[] withUsers(List<TrendPoint> points, List<Point> series) {
        var users = new TreeMap<Integer, Integer>();
        series.forEach(s -> users.put(s.second(), s.users()));
        if (users.isEmpty()) {
            return null;
        }
        var x = points.stream().mapToDouble(p -> {
            Map.Entry<Integer, Integer> at = users.floorEntry(p.second());
            return at == null ? users.firstEntry().getValue() : at.getValue();
        }).toArray();
        return fit(x, points.stream().mapToDouble(TrendPoint::value).toArray());
    }

    /** {相関係数, 傾き}。x が一定なら null。y が一定なら相関は 0。 */
    private static double[] fit(double[] x, double[] y) {
        double mx = 0;
        double my = 0;
        for (int i = 0; i < x.length; i++) {
            mx += x[i] / x.length;
            my += y[i] / y.length;
        }
        double xy = 0;
        double xx = 0;
        double yy = 0;
        for (int i = 0; i < x.length; i++) {
            xy += (x[i] - mx) * (y[i] - my);
            xx += (x[i] - mx) * (x[i] - mx);
            yy += (y[i] - my) * (y[i] - my);
        }
        if (xx < 1e-9) {
            return null;
        }
        return new double[] { yy < 1e-9 ? 0 : xy / Math.sqrt(xx * yy), xy / xx };
    }

    private static String num(double v) {
        var s = String.format(Locale.ROOT, "%.2f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String duration(int minutes) {
        return minutes < 120 ? minutes + "分" : minutes < 48 * 60 ? minutes / 60 + "時間" : minutes / 1440 + "日";
    }
}
