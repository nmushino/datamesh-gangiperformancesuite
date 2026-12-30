package io.quarkusdroneshop.gangi.domain.report;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;
import io.quarkusdroneshop.gangi.domain.settings.Features;

/**
 * 応答の遅さによる離脱の試算。式は公開調査をもとにした仮定で、実測ではない（docs/abandonment-research.md）。
 * 調査の値がない長さの時間は、延長して計算せず null にする。
 */
public final class Abandonment {
    /** 離脱率（%）と、1時間に失う注文の件数と金額。計算できない項目は null。 */
    public record Case(String name, Double percent, Double lostOrders, Double lostAmount) {
    }

    /** 負荷レベル1つ分。display は、画面の表示時間を使ったか。 */
    public record Row(int users, String phase, double seconds, boolean display, List<Case> cases) {
    }

    public record Result(int bouncePercent, Integer visitorsPerHour, Double buyPercent, Integer orderAmount,
            List<Row> rows) {
    }

    private record Curve(String name, double limitSeconds, DoubleUnaryOperator percent) {
    }

    /**
     * Google / SOASTA 2017: 1秒を基準にした、直帰の確率の増え方（秒, 割合）。点の間は直線で補う。
     * 7秒の値は Google の文書で確認した。3、5、6、10秒の値は他社の記事の引用で、原典は未確認。
     */
    private static final double[][] MID_POINTS = {{1, 0}, {3, 0.32}, {5, 0.90}, {6, 1.06}, {7, 1.13}, {10, 1.23}};

    private Abandonment() {
    }

    private static double increase(double[][] points, double seconds) {
        for (int i = 1; i < points.length; i++) {
            if (seconds <= points[i][0]) {
                double share = Math.max(0, seconds - points[i - 1][0]) / (points[i][0] - points[i - 1][0]);
                return points[i - 1][1] + share * (points[i][1] - points[i - 1][1]);
            }
        }
        return points[points.length - 1][1];
    }

    public static Result of(Report report, Features features) {
        double base = features.bouncePercent();
        var curves = List.of(
                new Curve("mid", MID_POINTS[MID_POINTS.length - 1][0], t -> base * (1 + increase(MID_POINTS, t))),
                // Akamai 2017: 2秒の遅れで、直帰率が 103% 増える。1秒からの遅れとみなす
                new Curve("high", 3, t -> base * (1 + 1.03 * Math.max(0, t - 1) / 2)));
        var rows = new ArrayList<Row>();
        for (var s : report.stages()) {
            // 1件も返っていないレベルは、時間が分からない
            if (s.requests() == 0 || s.unanswered() != null && s.unanswered() >= s.requests()) {
                continue;
            }
            boolean display = Boolean.TRUE.equals(s.displayJudged()) && s.displayMs() != null;
            double seconds = (display ? s.displayMs() : s.avgMs()) / 1000;
            var cases = curves.stream().map(c -> estimate(c, seconds, features)).toList();
            rows.add(new Row(s.users(), s.phase(), round(seconds, 1000), display, cases));
        }
        return new Result(features.bouncePercent(), features.visitorsPerHour(), features.buyPercent(),
                features.orderAmount(), rows);
    }

    private static Case estimate(Curve curve, double seconds, Features features) {
        if (seconds > curve.limitSeconds()) {
            return new Case(curve.name(), null, null, null);
        }
        double base = features.bouncePercent();
        double percent = Math.min(100, curve.percent().applyAsDouble(seconds));
        Double orders = null;
        Double amount = null;
        if (features.visitorsPerHour() != null && features.buyPercent() != null) {
            // 速いときに残る人のうち、遅さで余分に離れる割合だけ、注文が減るとみなす
            orders = features.visitorsPerHour() * features.buyPercent() / 100 * (percent - base) / (100 - base);
            if (features.orderAmount() != null) {
                amount = (double) Math.round(orders * features.orderAmount());
            }
            orders = round(orders, 10);
        }
        return new Case(curve.name(), round(percent, 10), orders, amount);
    }

    private static double round(double value, int scale) {
        return (double) Math.round(value * scale) / scale;
    }
}
