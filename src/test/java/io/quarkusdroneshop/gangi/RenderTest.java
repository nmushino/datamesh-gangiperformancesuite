package io.quarkusdroneshop.gangi;

import io.quarkusdroneshop.gangi.domain.monitoring.Render;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.RenderMonitor;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class RenderTest {
    @Test
    void summarizesByStepAndUsers() {
        var mapper = new ObjectMapper();
        var monitor = new RenderMonitor(null, mapper, List.of(), List.of(), List.of("top", "order"));
        for (int display : new int[] { 100, 300, 200 }) {
            monitor.add(10, 2, 0, mapper.readTree(
                    "[{\"step\":0,\"ok\":true,\"responseMs\":10,\"fcpMs\":null,\"displayMs\":" + display
                            + ",\"scriptMs\":5,\"layoutMs\":1}]"));
        }
        monitor.add(20, 4, 0, mapper.readTree("[{\"step\":1,\"ok\":false,\"error\":\"HTTP 500\"}]"));
        assertEquals(List.of(100.0, 300.0, 200.0), monitor.during(10, 20).get(0));
        assertTrue(monitor.during(11, 20).isEmpty());
        assertEquals(300, Render.percentile(monitor.during(0, 20).get(0), 95));
        var result = monitor.summary();
        assertEquals(4, result.runs());
        assertEquals(1, result.failedRuns());
        assertEquals("order: HTTP 500", result.error());
        assertEquals(1, result.steps().size());
        assertEquals(200, result.steps().get(0).displayMs());
        assertEquals(300, result.steps().get(0).p90DisplayMs());
        assertEquals(300, result.steps().get(0).p95DisplayMs());
        assertEquals(0, result.steps().get(0).step());
        assertTrue(result.steps().get(0).fcpMs() == null);
        assertEquals(2, result.levels().get(0).users());
    }

    @Test
    void limitSearchNeverMeasuresDisplayTime() {
        assertTrue(config("normal").render());
        assertTrue(!config("limit").render());
    }

    private static RunConfig config(String mode) {
        return new RunConfig("s", 1, 1, 1, 1, 1, 1, 1, 1, 1, true, true, null, mode, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, true, null);
    }
}
