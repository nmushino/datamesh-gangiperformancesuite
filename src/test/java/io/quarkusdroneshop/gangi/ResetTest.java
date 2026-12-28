package io.quarkusdroneshop.gangi;

import static io.quarkusdroneshop.gangi.GangiTest.api;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/** 初期化で消えるものと、残るもの。 */
@QuarkusTest
class ResetTest {
    private static List<?> list(String path) {
        return api().get(path).then().statusCode(200).extract().jsonPath().getList("$");
    }

    @Test
    void resetKeepsOnlySettings() {
        api().body(Map.of("host", "reset.example.com", "note", "", "consent", true)).post("/api/hosts").then()
                .statusCode(200);
        api().body(Map.of("name", "s", "baseUrl", "http://localhost:1", "csv", "",
                "steps", List.of(Map.of("name", "top", "method", "GET", "path", "/"))))
                .post("/api/scenarios").then().statusCode(200);
        api().body(Map.of("url", "http://localhost:1/v1", "model", "m", "authorization", "")).put("/api/ai").then()
                .statusCode(200);

        // 確認が無ければ消さない
        api().body(Map.of("confirm", false)).post("/api/reset").then().statusCode(400);
        assertTrue(!list("/api/scenarios").isEmpty());

        api().body(Map.of("confirm", true)).post("/api/reset").then().statusCode(204);
        for (var path : List.of("/api/scenarios", "/api/targets", "/api/disks", "/api/reports", "/api/schedules")) {
            assertEquals(List.of(), list(path), path);
        }
        // 起動時に指定したドメインだけが残る
        assertEquals(List.of("localhost", "127.0.0.1"),
                api().get("/api/settings").then().extract().jsonPath().getList("allowedHosts"));
        assertEquals("m", api().get("/api/ai").then().extract().jsonPath().getString("model"));
        api().body(Map.of("url", "", "model", "", "authorization", "")).put("/api/ai").then().statusCode(200);
    }
}
