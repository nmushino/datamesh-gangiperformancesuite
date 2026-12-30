package io.quarkusdroneshop.gangi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Arrays;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.load.Stage;
import io.quarkusdroneshop.gangi.domain.report.Abandonment;
import io.quarkusdroneshop.gangi.domain.report.Report;
import io.quarkusdroneshop.gangi.domain.report.WaitingCost;
import io.quarkusdroneshop.gangi.domain.settings.Features;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 離脱の試算。期待値は docs/abandonment-research.md の表と同じ。 */
class AbandonmentTest {
    private static Stage stage(int users, double avgMs, Double displayMs, Boolean judged) {
        return new Stage(users, 10, 100, 10, avgMs, avgMs, 0, true, "", null, null, displayMs, judged, 0L);
    }

    private static Report report(Stage... stages) {
        var mapper = JsonMapper.builder().build();
        var json = mapper.createObjectNode();
        json.set("stages", mapper.valueToTree(Arrays.asList(stages)));
        Arrays.stream(Report.class.getRecordComponents()).filter(c -> c.getType().isPrimitive())
                .forEach(c -> {
                    if (c.getType() == boolean.class) {
                        json.put(c.getName(), false);
                    } else {
                        json.put(c.getName(), 0);
                    }
                });
        return mapper.treeToValue(json, Report.class);
    }

    private static List<Double> percents(Abandonment.Row row) {
        return row.cases().stream().map(Abandonment.Case::percent).toList();
    }

    @Test
    void 調査の範囲より先は中は止め厳しめは全員が離れる時間まで延ばす() {
        var result = Abandonment.of(report(stage(10, 1000, null, null), stage(20, 3000, null, null),
                stage(30, 7000, null, null), stage(40, 11_000, null, null)),
                new Features(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
        assertEquals(List.of(30.0, 30.0), percents(result.rows().get(0)));
        assertEquals(List.of(39.6, 60.9), percents(result.rows().get(1)));
        assertEquals(List.of(63.9, 70.1), percents(result.rows().get(2)));
        assertEquals(List.of(66.9, 79.3), percents(result.rows().get(3)));
        assertEquals(List.of(true, false), result.rows().get(3).cases().stream().map(Abandonment.Case::atLeast).toList());
        assertNull(result.rows().get(1).cases().get(0).lostOrders());
    }

    @Test
    void 中は公表値の点の間を直線で補う() {
        var result = Abandonment.of(report(stage(10, 2000, null, null), stage(20, 4000, null, null),
                stage(30, 5000, null, null), stage(40, 6000, null, null), stage(50, 10_000, null, null)),
                new Features(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
        assertEquals(List.of(34.8, 48.3, 57.0, 61.8, 66.9),
                result.rows().stream().map(r -> r.cases().get(0).percent()).toList());
    }

    @Test
    void 入力した増加率で中を計算する() {
        var result = Abandonment.of(report(stage(10, 3000, null, null), stage(20, 8500, null, null)),
                new Features(null, null, null, null, null, null, null, null, null,
                        List.of(10.0, 20.0, 30.0, 40.0, 60.0), null, null, null, null, null));
        assertEquals(true, result.customIncrease());
        assertEquals(List.of(33.0, 45.0),
                result.rows().stream().map(r -> r.cases().get(0).percent()).toList());
    }

    @Test
    void 設定した時間で厳しめは全員が離れる() {
        var result = Abandonment.of(report(stage(10, 10_000, null, null), stage(20, 30_000, null, null)),
                new Features(null, null, null, null, null, null, null, null, null, null, 10, null, null, null, null));
        assertEquals(List.of(66.9, 100.0), percents(result.rows().get(0)));
        assertEquals(List.of(66.9, 100.0), percents(result.rows().get(1)));
    }

    @Test
    void 社内は基準を超えた待ち時間を人件費にする() {
        var result = WaitingCost.of(report(stage(10, 500, null, null), stage(20, 3000, null, null)),
                new Features(null, null, null, null, null, null, null, null, null, null, null, "internal", 10_000,
                        4000, null));
        assertEquals(0.0, result.rows().get(0).lostAmount());
        assertEquals(5.6, result.rows().get(1).lostHours());
        assertEquals(22222.0, result.rows().get(1).lostAmount());
    }

    @Test
    void 表示時間があれば使い失う注文と金額を出す() {
        var result = Abandonment.of(report(stage(10, 100, 3000.0, true), stage(20, 3000, 9000.0, false)),
                new Features(null, null, null, null, 30, 1000, 10.0, 500, null, null, null, null, null, null, null));
        var shown = result.rows().get(0);
        assertEquals(true, shown.display());
        // 1000人 × 10% ×（39.6 − 30）÷ 70
        assertEquals(13.7, shown.cases().get(0).lostOrders());
        assertEquals(6857.0, shown.cases().get(0).lostAmount());
        // 回数が足りない表示時間は使わない
        assertEquals(3.0, result.rows().get(1).seconds());
    }
}
