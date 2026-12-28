package io.quarkusdroneshop.gangi;

import static io.quarkusdroneshop.gangi.GangiTest.api;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import io.quarkus.test.junit.QuarkusTest;

/** 偽の Trino を相手に、データプロダクトの判定を確かめる。 */
@QuarkusTest
class ProductTest {
    private static final ConcurrentLinkedQueue<String> QUERIES = new ConcurrentLinkedQueue<>();

    private static final ConcurrentLinkedQueue<String> TOKENS = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<String> AUTHORIZED = new ConcurrentLinkedQueue<>();

    /** 最初の応答は nextUri を返し、続きで結果を返す。 */
    private static HttpServer trino() throws IOException {
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        var pending = new java.util.concurrent.ConcurrentHashMap<String, String>();
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            String body;
            if (path.equals("/v1/statement")) {
                var sql = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                QUERIES.add(sql);
                var auth = exchange.getRequestHeaders().getFirst("Authorization");
                if (auth != null) {
                    // トークンを使う場合は、利用者の名前を送らない
                    AUTHORIZED.add(auth + " " + exchange.getRequestHeaders().getFirst("X-Trino-User") + " " + sql);
                }
                var id = String.valueOf(System.nanoTime());
                pending.put(id, sql);
                // 別のホストを返しても、登録した接続先へ続きを問い合わせる
                body = "{\"nextUri\":\"http://elsewhere.invalid/v1/next/" + id + "\"}";
            } else if (path.equals("/token")) {
                TOKENS.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                body = "{\"access_token\":\"issued\",\"expires_in\":300}";
            } else if (path.equals("/shop/order")) {
                body = "order=A-1";
            } else {
                var sql = pending.remove(path.substring(path.lastIndexOf('/') + 1));
                if (sql.contains("broken")) {
                    body = "{\"error\":{\"message\":\"Table does not exist\"}}";
                } else if (sql.startsWith("SHOW COLUMNS")) {
                    body = "{\"data\":[[\"id\"],[\"order_id\"],[\"at\"]]}";
                } else if (sql.contains("HAVING")) {
                    body = "{\"data\":[[" + (sql.contains("dup") ? 2 : 0) + "]]}";
                } else if (sql.contains("date_diff")) {
                    body = "{\"data\":[[3]]}";
                } else if (sql.contains("count(DISTINCT")) {
                    body = "{\"data\":[[" + (sql.contains("'A-1'") ? 1 : 0) + "]]}";
                } else {
                    body = "{\"data\":[[" + (sql.contains("empty") ? 0 : 5) + "]]}";
                }
            }
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static Map<String, Object> product(String name, String table, String effect) {
        return Map.of("name", name, "source", Map.of("type", "trino", "table", table), "timeColumn", "at",
                "keyColumns", List.of("id"), "columns", List.of("id", "at"), "loadEffect", effect,
                "orderIdColumn", name.equals("good") ? "order_id" : "");
    }

    private static Map<String, Object> onSite(String name, String table, String site) {
        var p = new java.util.HashMap<String, Object>(product(name, table, "increase"));
        p.put("site", site);
        return p;
    }

    @Test
    void evaluate() throws Exception {
        var server = trino();
        var url = "http://localhost:" + server.getAddress().getPort();
        try {
            // サイト B は共通の接続先が無いので、B のデータプロダクトは別の接続先でトークンを取る
            api().body(Map.of("site", "B", "url", url, "tokenUrl", url + "/token", "clientId", "c",
                    "clientSecret", "${secret.trino_test}")).put("/api/trino").then().statusCode(204);
            api().body(Map.of("site", "B", "url", url, "clientId", "c", "clientSecret", "plain-value",
                    "tokenUrl", url + "/token")).put("/api/trino").then().statusCode(400);
            api().body(Map.of("url", url, "user", "", "authorization", "")).put("/api/trino").then().statusCode(204);
            // SQL に入れられない名前は受け付けない
            api().body(Map.of("products", List.of(product("bad", "t; DROP TABLE x", "increase"))))
                    .post("/api/products/import").then().statusCode(400);
            var imported = api().body(Map.of("products", List.of(product("good", "s.good", "increase"),
                    product("dup", "s.dup", "increase"), product("empty", "s.empty", "increase"),
                    product("rare", "s.empty_rare", "sometimes"), product("broken", "s.broken", "increase"),
                    onSite("b", "s.b_table", "B"),
                    Map.of("name", "kafka-only", "source", Map.of("type", "kafka-offset", "topic", "t")))))
                    .post("/api/products/import").then().statusCode(200).extract().jsonPath();
            assertEquals(6, imported.getInt("added"));
            assertEquals(1, imported.getInt("skipped"));
            var ids = api().get("/api/products").then().extract().jsonPath().getList("id", String.class);

            var scenario = api().body(Map.of("name", "order", "baseUrl", url, "csv", "", "steps",
                    List.of(Map.of("name", "order", "method", "GET", "path", "/shop/order", "extracts",
                            List.of(Map.of("name", "orderId", "type", "regex", "expr", "order=(\\S+)"))))))
                    .post("/api/scenarios").then().statusCode(200).extract().jsonPath().getString("id");
            var config = new java.util.HashMap<String, Object>(Map.of("scenarioId", scenario, "startUsers", 1,
                    "maxUsers", 1, "minIncrement", 1, "maxIncrement", 1, "stepSeconds", 1, "consent", true,
                    "goalP95Seconds", 5, "maxErrorPercent", 50, "targetUsers", 1));
            config.put("seed", 1);
            config.put("autoStop", false);
            config.put("productIds", ids);
            config.put("settleSeconds", 0);
            var run = api().body(config).post("/api/run").then().statusCode(200).extract().jsonPath().getString("id");
            for (int i = 0; i < 100 && !api().get("/api/run").jsonPath().getBoolean("finished"); i++) {
                Thread.sleep(200);
            }

            var report = api().get("/api/reports/" + run).then().statusCode(200).extract().jsonPath();
            var verdicts = new java.util.HashMap<String, String>();
            for (var name : List.of("good", "dup", "empty", "rare", "broken")) {
                verdicts.put(name, report.getString("productChecks.find { it.name == '" + name + "' }.verdict"));
            }
            assertEquals(Map.of("good", "pass", "dup", "fail", "empty", "fail", "rare", "unknown", "broken",
                    "unknown"), verdicts);
            assertEquals(3, report.getInt("productChecks.find { it.name == 'good' }.delaySeconds"));
            assertEquals(0, report.getInt("productChecks.find { it.name == 'good' }.lost"));
            assertFalse(report.getBoolean("passed"));
            assertTrue(QUERIES.stream().anyMatch(q -> q.contains("IN ('A-1')")));
            // B のデータプロダクトだけ、取得したトークンで読む
            assertEquals("pass", report.getString("productChecks.find { it.name == 'b' }.verdict"));
            assertEquals(1, TOKENS.size());
            assertTrue(TOKENS.peek().contains("grant_type=client_credentials"));
            assertFalse(AUTHORIZED.isEmpty());
            assertTrue(AUTHORIZED.stream().allMatch(a -> a.startsWith("Bearer issued null ") && a.contains("b_table")));
            api().get("/api/reports/" + run + "/export?format=html").then().statusCode(200);
            api().delete("/api/reports/" + run).then().statusCode(204);

            // データメッシュの機能を使わない設定では、同じ条件でも Trino に問い合わせない
            api().body(Map.of("dataMesh", false)).put("/api/features").then().statusCode(204);
            int before = QUERIES.size();
            var plain = api().body(config).post("/api/run").then().statusCode(200).extract().jsonPath()
                    .getString("id");
            for (int i = 0; i < 100 && !api().get("/api/run").jsonPath().getBoolean("finished"); i++) {
                Thread.sleep(200);
            }
            var off = api().get("/api/reports/" + plain).then().statusCode(200).extract().jsonPath();
            assertTrue(off.getList("productChecks") == null || off.getList("productChecks").isEmpty());
            assertEquals(before, QUERIES.size());
            assertTrue(api().get("/api/reports/" + plain + "/export?format=html").asString()
                    .contains("<body class=\"no-mesh\">"));
            api().delete("/api/reports/" + plain).then().statusCode(204);
        } finally {
            api().body(Map.of("dataMesh", true)).put("/api/features").then().statusCode(204);
            api().delete("/api/trino?site=B").then().statusCode(204);
            server.stop(0);
        }
    }
}
