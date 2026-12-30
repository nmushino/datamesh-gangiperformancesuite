package io.quarkusdroneshop.gangi.domain.report;

import java.util.List;
import io.quarkusdroneshop.gangi.domain.settings.Features;

/**
 * 社内システム向けの試算。基準を超える待ち時間は、すべて仕事が止まるとみなす（上限に近い値）。
 * 利用者は離れないので、離脱の調査は使わない。
 */
public final class WaitingCost {
    /** 1時間に失う時間（時間）と金額（円）。入力が足りない項目は null。 */
    public record Row(int users, String phase, double seconds, boolean display, Double lostHours, Double lostAmount) {
    }

    public record Result(Integer operationsPerHour, Integer hourlyCost, double baseSeconds, List<Row> rows) {
    }

    private WaitingCost() {
    }

    public static Result of(Report report, Features features) {
        var rows = LevelTime.of(report).stream().map(level -> {
            Double hours = null;
            Double amount = null;
            if (features.operationsPerHour() != null) {
                hours = features.operationsPerHour() * Math.max(0, level.seconds() - features.baseSeconds()) / 3600;
                if (features.hourlyCost() != null) {
                    amount = (double) Math.round(hours * features.hourlyCost());
                }
                hours = (double) Math.round(hours * 10) / 10;
            }
            return new Row(level.users(), level.phase(), (double) Math.round(level.seconds() * 1000) / 1000,
                    level.display(), hours, amount);
        }).toList();
        return new Result(features.operationsPerHour(), features.hourlyCost(), features.baseSeconds(), rows);
    }
}
