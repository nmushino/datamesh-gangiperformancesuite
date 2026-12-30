package io.quarkusdroneshop.gangi.infrastructure.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.scenario.Arrival;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import org.junit.jupiter.api.Test;

/** 負荷エージェントごとの到達の結果を足して、データプロダクトの合否を出す。 */
class ArrivalMergeTest {

    private static ArrivalTracker.ProductDelta delta(long arrived, long lost, long latencyMillis) {
        var latency = new Stats();
        for (int i = 0; i < arrived; i++) {
            latency.add(latencyMillis * 1_000_000L, true);
        }
        var hop = new Stats();
        hop.add(latencyMillis * 500_000L, true);
        return new ArrivalTracker.ProductDelta("order", arrived, lost, 0, 0, 0, 0, 0,
                lost > 0 ? "時間内に届きませんでした" : null, latency.drain(),
                List.of(new ArrivalTracker.PointDelta("Kafka", hop.drain(), null)), List.of());
    }

    @Test
    void 分けて集めた到達の結果を足して合否を出す() throws InterruptedException {
        var step = new Step("order", "POST", "/order", Map.of(), "", "", "", List.of(), 0, 0, null,
                new Arrival(null, "/result", "x", null, 10, 5.0, 1.0, false, List.of(), null, null));
        var tracker = new ArrivalTracker(null, List.of(step), new ConcurrentHashMap<>(), 95);
        tracker.merge(List.of(delta(90, 0, 100)));
        tracker.merge(List.of(delta(8, 2, 3000)));
        var product = tracker.finish().get(0);
        assertEquals(100, product.checked());
        assertEquals(2.0, product.lostPercent());
        assertEquals("Kafka", product.hops().get(0).name());
        assertEquals(2, product.hops().get(0).arrived());
        // 未着の割合が基準の 1% を超えるので不合格
        assertFalse(product.passed());
    }
}
