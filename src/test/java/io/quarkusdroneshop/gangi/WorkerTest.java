package io.quarkusdroneshop.gangi;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

/** 負荷エージェント。司令役の呼び出しだけを受け付け、指示された人数で負荷を出して結果を返す。 */
@QuarkusTest
@TestProfile(WorkerTest.Worker.class)
class WorkerTest {

    public static class Worker implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("gangi.role", "worker", "gangi.worker.token", "test-token");
        }
    }

    private static io.restassured.specification.RequestSpecification controller() {
        return given().contentType(ContentType.JSON).header("X-Gangi-Worker", "test-token");
    }

    @Test
    void 画面とAPIは出さずトークンのない呼び出しを拒む() {
        given().when().get("/").then().statusCode(404);
        given().when().get("/api/scenarios").then().statusCode(404);
        given().contentType(ContentType.JSON).body("{}").when().post("/worker/run").then().statusCode(401);
        given().header("X-Gangi-Worker", "wrong").contentType(ContentType.JSON).body("{}").when().post("/worker/run")
                .then().statusCode(401);
    }

    @Test
    void 指示された人数で送り結果を返して止まる() throws InterruptedException {
        // 送り先はこのアプリ自身。画面は出さないので 404 になるが、送信と集計は確かめられる
        var origin = "http://localhost:" + RestAssured.port;
        var scenario = Map.of("id", "s", "name", "s", "baseUrl", origin, "csv", "", "steps",
                List.of(Map.of("name", "get", "method", "GET", "path", "/q/health/live", "thinkMinMs", 50,
                        "thinkMaxMs", 50)));
        var config = new java.util.HashMap<String, Object>(Map.of("scenarioId", "s", "startUsers", 4, "maxUsers", 4,
                "minIncrement", 1, "maxIncrement", 1, "stepSeconds", 5, "seed", 1, "goalP95Seconds", 5.0,
                "maxErrorPercent", 1.0));
        config.putAll(Map.of("targetUsers", 4, "autoStop", false, "consent", true));
        // 2台のうちの1台目なので、4人のうち2人を受け持つ
        var plan = Map.of("runId", "r1", "config", config, "parts", List.of(Map.of("scenario", scenario, "weight", 1)),
                "hosts", List.of("localhost"), "index", 0, "count", 2);
        controller().body(plan).post("/worker/run").then().statusCode(204);
        var command = new java.util.HashMap<String, Object>(Map.of("segment", 0, "users", 4, "warmupSeconds", 0,
                "staggerMillis", 100));
        command.putAll(Map.of("slow", false, "stop", false, "unanswered", false));
        controller().body(command).post("/worker/run/r1").then().statusCode(200);
        Thread.sleep(600);
        var reply = controller().body(command).post("/worker/run/r1").then().statusCode(200).extract().jsonPath();
        assertTrue(reply.getInt("delta.statuses.200") > 0, reply.prettify());
        assertTrue(reply.getInt("delta.segments[0].steps.0.requests") > 0, reply.prettify());
        command.put("stop", true);
        controller().body(command).post("/worker/run/r1").then().statusCode(200).body("delta.errors.size()",
                equalTo(0));
        // 止めた後も、到達確認の結果を返せるように指示は受け付ける。知らないテストは拒む
        controller().body(command).post("/worker/run/r1").then().statusCode(200).body("checking", equalTo(0));
        controller().body(command).post("/worker/run/other").then().statusCode(409);
    }
}
