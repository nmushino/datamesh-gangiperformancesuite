package io.quarkusdroneshop.gangi;

import static io.quarkusdroneshop.gangi.GangiTest.api;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/** 一括設定。確認では保存せず、登録ではまとめて保存する。 */
@QuarkusTest
class SetupTest {
    private static Map<String, Object> file(String targetCluster) {
        return Map.of("hosts", List.of(Map.of("host", "setup.example.com")),
                "clusters", List.of(Map.of("name", "S1", "url", "https://api.setup.example.com:6443",
                        "token", "test-token", "ca", "")),
                "targets", List.of(Map.of("cluster", targetCluster, "namespace", "demo", "name", "web")),
                "trino", Map.of("url", "https://setup.example.com", "authorization", ""),
                "products", List.of(Map.of("name", "setup-p", "source", Map.of("type", "trino", "table", "a.b"))));
    }

    private static int count(String path) {
        return api().get(path).then().statusCode(200).extract().jsonPath().getList("$").size();
    }

    private static void post(boolean apply, boolean consent, Object file, int status) {
        api().body(Map.of("apply", apply, "consent", consent, "file", file)).post("/api/setup").then()
                .statusCode(status);
    }

    @Test
    void reviewThenRegister() {
        api().body(Map.of("confirm", true)).post("/api/reset").then().statusCode(204);
        var response = api().body(Map.of("apply", false, "file", file("S1"))).post("/api/setup").then()
                .statusCode(200).extract();
        assertEquals(5, response.jsonPath().getList("items").size());
        assertFalse(response.asString().contains("test-token"));
        assertEquals(0, count("/api/targets"));

        // 同意が無い、または一部が正しくなければ、何も保存しない
        post(true, false, file("S1"), 400);
        post(true, true, file("nowhere"), 400);
        assertEquals(0, count("/api/clusters/registered"));

        post(true, true, file("S1"), 200);
        post(true, true, file("S1"), 200);
        assertEquals(1, count("/api/targets"));
        assertEquals(1, count("/api/products"));
        assertEquals(1, count("/api/clusters/registered"));

        api().body(Map.of("confirm", true)).post("/api/reset").then().statusCode(204);
        api().delete("/api/clusters/S1").then().statusCode(204);
        api().body(Map.of("url", "", "user", "", "authorization", "")).put("/api/trino").then().statusCode(200);
    }
}
