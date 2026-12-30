package io.quarkusdroneshop.gangi;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

/** 設定画面からの、負荷エージェントの台数の確認と変更。クラスタの API は模擬する。 */
@QuarkusTest
@TestProfile(WorkersScaleTest.Cluster.class)
class WorkersScaleTest {
    private static final String PATH = "/apis/apps/v1/namespaces/shop/deployments/gangi-worker";

    public static class Cluster implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            // このメソッドは何度も呼ばれるので、模擬サーバーは最初の1回だけ作る
            var started = System.getProperty("test.fake.cluster.config");
            if (started != null) {
                var parts = started.split(" ");
                return config(parts[0], parts[1]);
            }
            try {
                var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                var replicas = new int[] { 2 };
                var patches = new CopyOnWriteArrayList<String>();
                server.createContext("/", exchange -> {
                    var method = exchange.getRequestMethod();
                    var path = exchange.getRequestURI().getPath();
                    var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String answer = "{}";
                    if (method.equals("PATCH") && path.equals(PATH + "/scale")) {
                        patches.add(exchange.getRequestHeaders().getFirst("Content-Type") + " " + body);
                        replicas[0] = Integer.parseInt(body.replaceAll("\\D", ""));
                    } else if (path.equals(PATH)) {
                        answer = "{\"spec\":{\"replicas\":" + replicas[0] + "},\"status\":{\"readyReplicas\":1}}";
                    } else if (path.equals("/patches")) {
                        answer = String.join("\n", patches);
                    }
                    var bytes = answer.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
                server.start();
                var namespace = Files.createTempFile("namespace", ".txt");
                Files.writeString(namespace, "shop");
                var url = "http://127.0.0.1:" + server.getAddress().getPort();
                System.setProperty("test.fake.cluster", url);
                System.setProperty("test.fake.cluster.config", url + " " + namespace);
                return config(url, namespace.toString());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private static Map<String, String> config(String url, String namespaceFile) {
            return Map.of("gangi.kube.url", url, "gangi.kube.namespace-file", namespaceFile,
                    "gangi.kube.token-file", "none", "gangi.kube.ca-file", "none",
                    "gangi.workers", "http://gangi-worker:8089", "gangi.worker.token", "test-token");
        }
    }

    @Test
    void 台数を読んで変える() {
        given().get("/api/workers").then().statusCode(200).body("enabled", equalTo(true)).body("replicas", equalTo(2))
                .body("ready", equalTo(1));
        for (int invalid : List.of(0, 21)) {
            given().header("X-Gangi", "1").contentType(ContentType.JSON).body(Map.of("replicas", invalid))
                    .put("/api/workers").then().statusCode(400).body(containsString("1〜20"));
        }
        given().header("X-Gangi", "1").contentType(ContentType.JSON).body(Map.of("replicas", 4)).put("/api/workers")
                .then().statusCode(200).body("replicas", equalTo(4));
        var sent = given().baseUri(System.getProperty("test.fake.cluster")).get("/patches").asString();
        assertEquals("application/merge-patch+json {\"spec\":{\"replicas\":4}}", sent);
    }
}
