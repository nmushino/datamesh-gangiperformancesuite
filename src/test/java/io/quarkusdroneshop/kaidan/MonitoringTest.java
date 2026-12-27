package io.quarkusdroneshop.kaidan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class MonitoringTest {
    static Monitoring.Result result(String role, Double cpu, Double memory) {
        var sample = new Monitoring.Sample(0, 1, 1, cpu, cpu, memory, memory, 0, 0);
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
}
