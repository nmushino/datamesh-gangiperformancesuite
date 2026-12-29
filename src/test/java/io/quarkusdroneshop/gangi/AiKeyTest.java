package io.quarkusdroneshop.gangi;

import static io.quarkusdroneshop.gangi.GangiTest.api;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/** 画面で登録した API キーは返さず、登録した接続先にだけ使う。 */
@QuarkusTest
class AiKeyTest {
    private static Map<String, String> form(String url, String key) {
        return Map.of("url", url, "model", "m", "authorization", "", "provider", "claude", "apiKey", key);
    }

    private static String get() {
        return api().get("/api/ai").then().statusCode(200).extract().asString();
    }

    @Test
    void keyIsNeverReturnedAndStaysWithItsUrl() {
        api().body(form("http://localhost:1", "")).put("/api/ai").then().statusCode(400);
        // ドメイン登録していないホストも使える
        api().body(form("https://ai.example.org", "dummy-key")).put("/api/ai").then().statusCode(200);
        api().body(form("", "")).put("/api/ai").then().statusCode(200);
        api().body(form("http://localhost:1", "bad key")).put("/api/ai").then().statusCode(400);
        api().body(form("http://localhost:1", "dummy-key")).put("/api/ai").then().statusCode(200);
        assertFalse(get().contains("dummy-key"));
        assertTrue(get().contains("\"keySaved\":true"));
        // 空欄で保存し直しても残る。別の URL には使わない
        api().body(form("http://localhost:1", "")).put("/api/ai").then().statusCode(200);
        api().body(form("http://localhost:2", "")).put("/api/ai").then().statusCode(400);
        api().body(form("", "")).put("/api/ai").then().statusCode(200);
        api().body(form("http://localhost:1", "")).put("/api/ai").then().statusCode(400);
    }
}
