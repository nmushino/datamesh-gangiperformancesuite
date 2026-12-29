package io.quarkusdroneshop.gangi;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

/** 応答のセキュリティヘッダーと、画面以外からの更新の拒否。 */
@QuarkusTest
class SecurityHeadersTest {

    @Test
    void 画面とAPIにセキュリティヘッダーが付く() {
        for (var path : new String[] { "/", "/app.js", "/api/scenarios" }) {
            given().when().get(path).then().statusCode(200)
                    .header("X-Content-Type-Options", equalTo("nosniff"))
                    .header("X-Frame-Options", equalTo("SAMEORIGIN"))
                    .header("Content-Security-Policy", containsString("script-src 'self'"));
        }
    }

    @Test
    void 画面の印がない更新は受け付けない() {
        given().contentType(ContentType.JSON).body("{\"confirm\":true}").when().post("/api/reset").then().statusCode(403);
    }
}
