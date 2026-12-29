package io.quarkusdroneshop.gangi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.domain.monitoring.QuarkusMetrics;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.KubeClient;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.PodMonitor;
import org.junit.jupiter.api.Test;

class MonitoringTest {
    public static Monitoring.Result result(String role, Double cpu, Double memory) {
        var sample = new Monitoring.Sample(0, 1, 1, cpu, cpu, memory, memory, 0, 0, null, null, null, null, null, null, null, null,
                null);
        return new Monitoring.Result("1", "web", role, cpu, memory, 0, 1, null, List.of(sample));
    }

    @Test
    void readsKubernetesQuantities() {
        assertEquals(250, KubeClient.cpuMilli("250m"), 0.001);
        assertEquals(2000, KubeClient.cpuMilli("2"), 0.001);
        assertEquals(1, KubeClient.cpuMilli("1000000n"), 0.001);
        assertEquals(1024, KubeClient.memoryMiB("1Gi"), 0.001);
        assertEquals(1, KubeClient.memoryMiB("1048576"), 0.001);
    }

    @Test
    void explainsTheLimit() {
        assertTrue(Monitoring.cause(true, List.of(result("app", 94.0, 50.0))).contains("CPU不足が有力"));
        assertTrue(Monitoring.cause(true, List.of(result("app", 40.0, 50.0))).contains("余裕があります"));
        assertTrue(Monitoring.cause(true, List.of(result("app", null, null))).contains("上限が無い"));
        assertTrue(Monitoring.cause(false, List.of(result("app", 20.0, 20.0))).contains("達していません"));
        assertTrue(Monitoring.loadSideBusy(List.of(result("load", 85.0, 10.0))));
    }

    @Test
    void readsQuarkusMetricsAndTurnsTotalsIntoRates() {
        var first = QuarkusMetrics.parse(metrics(1.0, 100, 2.0), 0);
        var second = QuarkusMetrics.parse(metrics(2.0, 300, 6.0), 10_000_000_000L);
        assertEquals(100, first.heapMiB(), 0.001);
        assertEquals(400, first.heapMaxMiB(), 0.001);
        var previous = new java.util.HashMap<String, java.util.Deque<QuarkusMetrics.Reading>>();
        PodMonitor.sample(0, 1, List.of(pod(first)), previous);
        var sample = PodMonitor.sample(10, 1, List.of(pod(second)), previous);
        assertEquals(25, sample.heapPercent(), 0.001);
        assertEquals(10, sample.gcPercent(), 0.001);
        assertEquals(20, sample.serverRps(), 0.001);
        assertEquals(20, sample.serverMs(), 0.001);
        assertEquals(30, sample.threads(), 0.001);

        // 0.5秒の間に 1 秒分の停止が加わっても、直近2秒間の割合になる。2秒たつまでは出さない
        var history = new java.util.HashMap<String, java.util.Deque<QuarkusMetrics.Reading>>();
        Double gc = null;
        for (int i = 0; i <= 6; i++) {
            var at = QuarkusMetrics.parse(metrics(i < 6 ? 1.0 : 2.0, 100, 2.0), i * 500_000_000L);
            gc = PodMonitor.sample(i / 2.0, 1, List.of(pod(at)), history).gcPercent();
            if (i < 4) {
                assertEquals(null, gc);
            }
        }
        assertEquals(50, gc, 0.001);
    }

    @Test
    void readsTheConnectionPool() {
        var history = new java.util.HashMap<String, java.util.Deque<QuarkusMetrics.Reading>>();
        PodMonitor.sample(0, 1, java.util.List.of(pod(QuarkusMetrics.parse(pool(2, 0, 10, 100), 0))), history);
        var sample = PodMonitor.sample(2, 1,
                java.util.List.of(pod(QuarkusMetrics.parse(pool(5, 7, 20, 2100), 2_000_000_000L))), history);
        assertEquals(5, sample.dbActive());
        assertEquals(7, sample.dbAwaiting());
        assertEquals(200, sample.dbWaitMs());
        var result = new Monitoring.Result("1", "web", "app", 10.0, 10.0, 0, 1, null, java.util.List.of(sample));
        org.junit.jupiter.api.Assertions.assertTrue(
                Monitoring.cause(true, java.util.List.of(result)).contains("DB 接続が足りない可能性"));
    }

    private static String pool(int active, int awaiting, int acquired, int waitMs) {
        return metrics(0, 0, 0) + """
                agroal_active_count{datasource="default"} %d
                agroal_awaiting_count{datasource="default"} %d
                agroal_acquire_count_total{datasource="default"} %d
                agroal_blocking_time_total_milliseconds{datasource="default"} %d
                """.formatted(active, awaiting, acquired, waitMs);
    }

    private static Monitoring.Pod pod(QuarkusMetrics.Reading jvm) {
        return new Monitoring.Pod("web-1", "Running", 0, null, null, null, null, jvm, null);
    }

    private static String metrics(double gc, int requests, double seconds) {
        return """
                # TYPE jvm_memory_used_bytes gauge
                jvm_memory_used_bytes{area="heap",id="G1 Eden Space",} 1.048576E8
                jvm_memory_used_bytes{area="nonheap",id="Metaspace",} 5.0E7
                jvm_memory_max_bytes{area="heap",id="G1 Eden Space",} -1.0
                jvm_memory_max_bytes{area="heap",id="G1 Old Gen",} 4.194304E8
                jvm_threads_live_threads 30.0
                jvm_gc_pause_seconds_sum{action="end of minor GC",} %s
                http_server_requests_seconds_count{uri="/order",} %d
                http_server_requests_seconds_sum{uri="/order",} %s
                http_server_requests_seconds_count{uri="/q/metrics",} 999
                """.formatted(gc, requests, seconds);
    }
}
