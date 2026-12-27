package io.quarkusdroneshop.demo;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import com.sun.management.OperatingSystemMXBean;

import io.smallrye.common.annotation.Blocking;

import jakarta.inject.Singleton;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/**
 * 手元には Kubernetes が無いので、監視が読むクラスタ API の代わりを返す。
 * このアプリ自身を、プロジェクト demo の Deployment quarkus-demo（Pod 1つ）に見せる。
 */
@Singleton
@Path("/")
public class FakeClusterResource {
    private static final Map<String, Object> METADATA = Map.of("name", "quarkus-demo-1");

    private long measuredAt;
    private long measuredMilli;

    /** getProcessCpuLoad は前回からの値なので、続けて聞かれたら（監視対象が複数のとき）前の値を返す。 */
    private synchronized long cpuMilli() {
        if (System.nanoTime() - measuredAt > 1_000_000_000L) {
            var os = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
            measuredMilli = Math.round(Math.max(0, os.getProcessCpuLoad()) * os.getAvailableProcessors() * 1000);
            measuredAt = System.nanoTime();
        }
        return measuredMilli;
    }

    @GET
    @Path("/apis/apps/v1/namespaces/demo/deployments/quarkus-demo")
    public Map<String, Object> deployment() {
        return Map.of("spec", Map.of("selector", Map.of("matchLabels", Map.of("app", "quarkus-demo"))));
    }

    @GET
    @Path("/api/v1/namespaces/demo/pods")
    public Map<String, Object> pods() {
        return Map.of("items", List.of(Map.of("metadata", METADATA,
                "spec", Map.of("containers", List.of(Map.of("resources",
                        Map.of("limits", Map.of("cpu", "2", "memory", "512Mi"))))),
                "status", Map.of("phase", "Running", "containerStatuses", List.of(Map.of("restartCount", 0))))));
    }

    @GET
    @Path("/apis/metrics.k8s.io/v1beta1/namespaces/demo/pods")
    public Map<String, Object> usage() {
        var memory = ManagementFactory.getMemoryMXBean();
        long milli = cpuMilli();
        long kib = (memory.getHeapMemoryUsage().getCommitted() + memory.getNonHeapMemoryUsage().getCommitted()) / 1024;
        return Map.of("items", List.of(Map.of("metadata", METADATA,
                "containers", List.of(Map.of("usage", Map.of("cpu", milli + "m", "memory", kib + "Ki"))))));
    }

    /** Pod プロキシの代わりに、自分の /q/metrics をそのまま返す。 */
    @GET
    @Path("/api/v1/namespaces/demo/pods/{pod}/proxy/q/metrics")
    @Produces(MediaType.TEXT_PLAIN)
    @Blocking
    public String metrics() throws IOException, InterruptedException {
        try (var http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:8091/q/metrics")).build(),
                    HttpResponse.BodyHandlers.ofString()).body();
        }
    }
}
