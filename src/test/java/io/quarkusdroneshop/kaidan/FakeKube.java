package io.quarkusdroneshop.kaidan;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

/** 上限 500m の Pod が 475m 使っている偽の Kubernetes API。監視の2回目以降は再起動が1回増える。 */
public class FakeKube implements QuarkusTestResourceLifecycleManager {
    private HttpServer server;
    private final AtomicInteger podCalls = new AtomicInteger();

    @Override
    public Map<String, String> start() {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            if (path.equals("/api/v1/namespaces/secured/pods")) {
                var ok = "Bearer test.token".equals(exchange.getRequestHeaders().getFirst("Authorization"));
                var reply = "{\"items\":[{},{}]}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(ok ? 200 : 401, reply.length);
                exchange.getResponseBody().write(reply);
                exchange.close();
                return;
            }
            int status = 200;
            String body;
            // 記録用ブラウザ (recorder/) の代わり
            if (path.equals("/status")) {
                var reply = "{\"recording\":false}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
                exchange.close();
                return;
            }
            if (path.equals("/start") || path.equals("/stop")) {
                boolean fromApp = exchange.getRequestHeaders().containsKey("X-Recorder");
                var reply = (path.equals("/start") ? "{}" : "{\"log\":{\"entries\":[{\"request\":{\"method\":\"POST\","
                        + "\"url\":\"http://localhost:1/login\",\"headers\":[],\"postData\":{\"text\":"
                        + "\"user=a&password=hunter2\"}},\"response\":{\"status\":200,\"content\":{}}}]}}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(fromApp ? 200 : 404, reply.length);
                exchange.getResponseBody().write(reply);
                exchange.close();
                return;
            }
            if (path.equals("/apis/apps/v1/namespaces/shop/deployments/web")) {
                body = "{\"spec\":{\"selector\":{\"matchLabels\":{\"app\":\"web\"}}}}";
            } else if (path.equals("/api/v1/namespaces/shop/pods")) {
                int restarts = podCalls.incrementAndGet() > 2 ? 3 : 2;
                body = "{\"items\":[{\"metadata\":{\"name\":\"web-1\"},\"spec\":{\"containers\":[{\"resources\":"
                        + "{\"limits\":{\"cpu\":\"500m\",\"memory\":\"1Gi\"}}}]},\"status\":{\"phase\":\"Running\","
                        + "\"containerStatuses\":[{\"restartCount\":" + restarts + "}]}}]}";
            } else if (path.equals("/apis/metrics.k8s.io/v1beta1/namespaces/shop/pods")) {
                body = "{\"items\":[{\"metadata\":{\"name\":\"web-1\"},\"containers\":[{\"usage\":"
                        + "{\"cpu\":\"475000000n\",\"memory\":\"262144Ki\"}}]}]}";
            } else if (path.equals("/api/v1/namespaces/shop/pods/web-1:8080/proxy/q/metrics")) {
                body = "jvm_memory_used_bytes{area=\"heap\"} 1.048576E8\njvm_threads_live_threads 30.0\n";
            } else {
                status = 404;
                body = "{}";
            }
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        var url = "http://localhost:" + server.getAddress().getPort();
        return Map.of("kaidan.kube.url", url, "kaidan.recorder.url", url);
    }

    @Override
    public void stop() {
        server.stop(0);
    }
}
