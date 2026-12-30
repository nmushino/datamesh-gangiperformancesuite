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

    private Abandonment() {
    }

    public static Result of(Report report, Features features) {
        double base = features.bouncePercent();
        var curves = List.of(
                // 動画の調査: 2秒を超えた1秒ごとに 5.8 ポイント。10秒までとしたのは当方の判断
                new Curve("low", 10, t -> base + 5.8 * Math.max(0, t - 2)),
                // Google 2017: 1秒から7秒で、直帰の確率が 113% 増える。途中は直線
                new Curve("mid", 7, t -> base * (1 + 1.13 * Math.max(0, t - 1) / 6)),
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
