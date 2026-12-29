package io.quarkusdroneshop.gangi.infrastructure.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.scenario.Csv;
import io.quarkusdroneshop.gangi.domain.scenario.Step;

/** 実行するシナリオを、集計と送信に使う形に並べたもの。 */
final class Catalogue {
    /** 全シナリオのステップを順に並べたもの。集計はこの番号で行う。 */
    final List<Step> steps = new ArrayList<>();
    final List<String> stepNames = new ArrayList<>();
    final int[] offsets;
    final List<List<Map<String, String>>> rows = new ArrayList<>();

    Catalogue(List<Part> parts) {
        boolean mixed = parts.size() > 1;
        this.offsets = new int[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            var scenario = parts.get(i).scenario();
            offsets[i] = steps.size();
            rows.add(Csv.parse(scenario.csv()));
            for (var step : scenario.steps()) {
                steps.add(step);
                stepNames.add(mixed ? scenario.name() + "：" + step.name() : step.name());
            }
        }
    }
}
