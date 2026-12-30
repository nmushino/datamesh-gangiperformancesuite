package io.quarkusdroneshop.gangi.domain.report;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;
import io.quarkusdroneshop.gangi.domain.settings.Features;

/**
 * 応答の遅さによる離脱の試算。式は公開調査をもとにした仮定で、実測ではない（docs/abandonment-research.md）。
 * 中は、最後の調査の値（10秒）より先を同じ値で止め、下限とする。
 * 厳しめは、調査の値（3秒）より先を、全員が離れる時間（仮定）まで直線で結ぶ。
 */
public final class Abandonment {
    /**
     * 離脱率（%）と、1時間に失う注文の件数と金額。計算できない項目は null。
     * atLeast は、調査の範囲を超えたため、最後の値で止めた下限であること。
     */
    public record Case(String name, Double percent, Double lostOrders, Double lostAmount, boolean atLeast) {
    }

    /** 負荷レベル1つ分。display は、画面の表示時間を使ったか。 */
    public record Row(int users, String phase, double seconds, boolean display, List<Case> cases) {
    }

    public record Result(int bouncePercent, Integer visitorsPerHour, Double buyPercent, Integer orderAmount,
            boolean customIncrease, int allLeaveSeconds, List<Row> rows) {
    }

    /** holdAfter より長い時間は、holdAfter の値で止める。 */
    private record Curve(String name, double holdAfter, DoubleUnaryOperator percent) {
    }

    /** 「中」の増加率の点の時間（秒）。増加率は Features.midIncreases。 */
    private static final double[] MID_SECONDS = {3, 5, 6, 7, 10};

    private Abandonment() {
    }

    /** 1秒を0として、点の間を直線で補った増加の割合。 */
    private static double increase(List<Double> percents, double seconds) {
        double from = 1;
        double value = 0;
        for (int i = 0; i < MID_SECONDS.length; i++) {
            double next = percents.get(i) / 100;
            if (seconds <= MID_SECONDS[i]) {
                return value + Math.max(0, seconds - from) / (MID_SECONDS[i] - from) * (next - value);
            }
            from = MID_SECONDS[i];
            value = next;
        }
        return value;
    }

    public static Result of(Report report, Features features) {
        double base = features.bouncePercent();
        var curves = List.of(
                new Curve("mid", MID_SECONDS[MID_SECONDS.length - 1],
                        t -> base * (1 + increase(features.midIncreases(), t))),
                new Curve("high", Double.MAX_VALUE, t -> high(base, t, features.allLeaveSeconds())));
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
                features.orderAmount(),
                !Features.DEFAULT_MID_INCREASES.equals(features.midIncreases()), features.allLeaveSeconds(), rows);
    }

    /** Akamai 2017: 2秒の遅れで、直帰率が 103% 増える。1秒からの遅れとみなす。3秒より先は仮定。 */
    private static double high(double base, double seconds, int allLeaveSeconds) {
        double known = base * (1 + 1.03 * Math.max(0, Math.min(seconds, 3) - 1) / 2);
        if (seconds <= 3) {
            return known;
        }
        double atThree = Math.min(100, known);
        return atThree + (100 - atThree) * Math.min(1, (seconds - 3) / (allLeaveSeconds - 3));
    }

    private static Case estimate(Curve curve, double seconds, Features features) {
        double base = features.bouncePercent();
        double percent = Math.min(100, curve.percent().applyAsDouble(Math.min(seconds, curve.holdAfter())));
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
        return new Case(curve.name(), round(percent, 10), orders, amount, seconds > curve.holdAfter());
    }

    private static double round(double value, int scale) {
        return (double) Math.round(value * scale) / scale;
    }
}
