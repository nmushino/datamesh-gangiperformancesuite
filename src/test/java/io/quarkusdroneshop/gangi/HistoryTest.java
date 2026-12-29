package io.quarkusdroneshop.gangi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

class HistoryTest {
    private static Model.Report report(int day, String scenario, int maxUsers, int comfortable, double p95) {
        var json = new ObjectMapper();
        var config = Map.of("scenarioId", scenario, "startUsers", 10, "maxUsers", maxUsers, "minIncrement", 10,
                "maxIncrement", 10, "stepSeconds", 60, "seed", 1, "goalP95Seconds", 1.0, "maxErrorPercent", 1.0,
                "targetUsers", 50);
        var full = new java.util.HashMap<String, Object>(config);
        full.put("autoStop", true);
        full.put("consent", true);
        var total = Map.of("name", "all", "requests", 100, "avgMs", p95, "p95Ms", p95, "errorPercent", 0.0);
        var map = new java.util.HashMap<String, Object>();
        map.put("id", "r" + day);
        map.put("scenarioName", scenario);
        map.put("baseUrl", "http://localhost:8088");
        map.put("startedAt", "2026-12-0" + day + "T00:00:00Z");
        map.put("config", full);
        map.put("comfortableUsers", comfortable);
        map.put("total", total);
        map.put("steps", List.of(Map.of("name", "1 GET /", "requests", 1, "avgMs", 1, "p95Ms", 1, "errorPercent", 0)));
        for (var key : List.of("durationSeconds", "peakRps", "peakRpsUsers", "breakUsers", "generatorCpuPercent")) {
            map.put(key, 0);
        }
        map.put("passed", true);
        return json.convertValue(map, Model.Report.class);
    }

    @Test
    void judgesAgainstRunsWithTheSameConditions() {
        var past = List.of(report(1, "a", 50, 50, 100), report(2, "a", 50, 50, 105), report(3, "a", 50, 50, 110),
                report(4, "a", 200, 200, 900), report(5, "b", 50, 50, 100));
        var result = History.of(report(6, "a", 50, 30, 200), past);

        assertEquals(3, result.comparable());
        assertEquals(List.of("similar", "conditions", "same", "same", "same"),
                result.runs().stream().map(History.Run::match).toList());
        var response = result.metrics().stream().filter(m -> m.key().equals("responseMs")).findFirst().orElseThrow();
        assertEquals("worse", response.judgement());
        assertTrue(response.worsening());
        assertEquals("worse", result.metrics().get(0).judgement());
    }

    @Test
    void doesNotJudgeWithFewRuns() {
        var result = History.of(report(3, "a", 50, 30, 200), List.of(report(1, "a", 50, 50, 100)));
        assertEquals("unknown", result.metrics().get(0).judgement());
    }
}
