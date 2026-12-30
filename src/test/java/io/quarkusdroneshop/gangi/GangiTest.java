package io.quarkusdroneshop.gangi;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkusdroneshop.gangi.domain.dataproduct.HopStat;
import io.quarkusdroneshop.gangi.domain.dataproduct.SchemaCheck;
import io.quarkusdroneshop.gangi.domain.load.LevelPlan;
import io.quarkusdroneshop.gangi.domain.load.Point;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.load.ScenarioStat;
import io.quarkusdroneshop.gangi.domain.load.StepStat;
import io.quarkusdroneshop.gangi.domain.monitoring.Disk;
import io.quarkusdroneshop.gangi.domain.monitoring.Lag;
import io.quarkusdroneshop.gangi.domain.monitoring.LagResult;
import io.quarkusdroneshop.gangi.domain.monitoring.TrendPoint;
import io.quarkusdroneshop.gangi.domain.report.Report;
import io.quarkusdroneshop.gangi.domain.report.Thinning;
import io.quarkusdroneshop.gangi.domain.report.Trends;
import io.quarkusdroneshop.gangi.domain.scenario.Arrival;
import io.quarkusdroneshop.gangi.domain.scenario.Choices;
import io.quarkusdroneshop.gangi.domain.scenario.Correlator;
import io.quarkusdroneshop.gangi.domain.scenario.Csv;
import io.quarkusdroneshop.gangi.domain.scenario.Hop;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.infrastructure.external.AiReview;
import io.quarkusdroneshop.gangi.infrastructure.http.Preview;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.ConnectProbe;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.Connections;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.DiskMonitor;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.LagMonitor;
import io.quarkusdroneshop.gangi.infrastructure.run.Schedules;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

@QuarkusTest
@QuarkusTestResource(FakeKube.class)
class GangiTest {
    static HttpServer target;
    static String origin;

    /** CSRF トークンと Cookie が合わないと 403 を返す対象。 */
    @BeforeAll
    static void startTarget() throws IOException {
        target = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        target.createContext("/", exchange -> {
            int status = 200;
            String body;
            if (exchange.getRequestMethod().equals("GET")) {
                var token = "t" + System.nanoTime();
                exchange.getResponseHeaders().add("Set-Cookie", "session=" + token + "; Path=/");
                body = "<input type=\"hidden\" name=\"_csrf\" value=\"" + token + "\">";
            } else {
                var sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var cookie = String.valueOf(exchange.getRequestHeaders().getFirst("Cookie"));
                var token = cookie.replace("session=", "");
                status = sent.contains("_csrf=" + token) ? 302 : 403;
                body = "";
            }
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        // 直近1秒に送ってきた仮想ユーザーが23人を超えると遅くなる対象
        var seen = new java.util.concurrent.ConcurrentHashMap<String, Long>();
        target.createContext("/capacity", exchange -> {
            long now = System.nanoTime();
            seen.put(exchange.getRequestHeaders().getFirst("X-VU"), now);
            seen.values().removeIf(t -> now - t > 1_000_000_000L);
            if (seen.size() > 23) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        // 応答が1段より長くかかって失敗する対象
        target.createContext("/stuck", exchange -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        target.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        target.start();
        origin = "http://localhost:" + target.getAddress().getPort();
    }

    @AfterAll
    static void stopTarget() {
        target.stop(0);
    }

    static RequestSpecification api() {
        return given().contentType(ContentType.JSON).header("X-Gangi", "1");
    }

    static Map<String, Object> entry(String method, String path, int status, String post, String content) {
        var request = new java.util.HashMap<String, Object>(Map.of("method", method, "url", origin + path,
                "headers", List.of(Map.of("name", "Content-Type", "value", "application/x-www-form-urlencoded"),
                        Map.of("name", "Cookie", "value", "session=recorded"))));
        if (post != null) {
            request.put("postData", Map.of("text", post));
        }
        return Map.of("startedDateTime", "2026-12-27T00:00:00.000Z", "time", 5, "request", request, "response",
                Map.of("status", status, "content", Map.of("mimeType", "text/html", "text", content)));
    }

    @Test
    void importRunAndReport() throws InterruptedException {
        var har = Map.of("log", Map.of("entries", List.of(
                entry("GET", "/login", 200, null, "<input type=\"hidden\" name=\"_csrf\" value=\"abc123\">"),
                entry("GET", "/logo.png", 200, null, ""),
                entry("POST", "/login", 302, "user=a&password=hunter2&_csrf=abc123", ""))));
        var imported = api().body(Map.of("name", "login", "har", har, "skipStatic", true, "mask", true,
                "detectCsrf", true)).post("/api/scenarios/import").then().statusCode(200).extract().jsonPath();
        assertEquals(1, imported.getInt("skipped"));
        var body = imported.getString("scenario.steps[1].body");
        assertEquals("user=a&password=${password}&_csrf=${_csrf}", body);
        // 本文のパスワードは保存せず、CSV の列だけを用意する
        assertEquals("password\n", imported.getString("scenario.csv"));
        var id = imported.getString("scenario.id");

        // CSV の値は空なので、固定値に置き換えて実行する
        var scenario = imported.getMap("scenario");
        @SuppressWarnings("unchecked")
        var steps = (List<Map<String, Object>>) scenario.get("steps");
        steps.get(1).put("body", "user=a&password=x&_csrf=${_csrf}");
        steps.forEach(s -> {
            s.put("thinkMinMs", 50);
            s.put("thinkMaxMs", 100);
        });
        api().body(scenario).put("/api/scenarios/" + id).then().statusCode(200);
        api().post("/api/scenarios/" + id + "/try").then().statusCode(200)
                .body("ok", org.hamcrest.Matchers.contains(true, true));

        var config = new java.util.HashMap<String, Object>(Map.of("scenarioId", id, "startUsers", 2, "maxUsers", 6,
                "minIncrement", 2, "maxIncrement", 2, "stepSeconds", 2, "seed", 1, "goalP95Seconds", 2.0,
                "maxErrorPercent", 1.0, "targetUsers", 4));
        config.put("autoStop", true);
        config.put("consent", false);

        var target = Map.of("cluster", "このクラスタ", "namespace", "shop", "kind", "Deployment", "name", "web",
                "role", "app");
        api().body(target).post("/api/targets/check").then().statusCode(200)
                .body("[0].cpuLimitMilli", org.hamcrest.Matchers.is(500.0f));
        api().body(Map.of("cluster", "このクラスタ", "namespace", "shop/../x", "kind", "Deployment", "name", "web",
                "role", "app")).post("/api/targets/check").then().statusCode(400);
        api().body(Map.of("cluster", "http://evil.test", "namespace", "shop", "kind", "Deployment", "name", "web",
                "role", "app")).post("/api/targets").then().statusCode(400);
        var targetId = api().body(target).post("/api/targets").then().statusCode(200).extract().jsonPath()
                .getString("id");
        config.put("targetIds", List.of(targetId));
        api().body(config).post("/api/run").then().statusCode(400);
        config.put("consent", true);
        var runId = api().body(config).post("/api/run").then().statusCode(200).extract().jsonPath().getString("id");
        api().body(config).post("/api/run").then().statusCode(409);

        for (int i = 0; i < 100; i++) {
            if (api().get("/api/run").jsonPath().getBoolean("finished")) {
                break;
            }
            Thread.sleep(200);
        }
        var report = api().get("/api/reports/" + runId).then().statusCode(200);
        report.body("passed", org.hamcrest.Matchers.is(true)).body("comfortableUsers", org.hamcrest.Matchers.is(6))
                .body("errors", org.hamcrest.Matchers.anEmptyMap());
        report.body("monitors[0].cpuMax", org.hamcrest.Matchers.is(95.0f))
                .body("monitors[0].memoryMax", org.hamcrest.Matchers.is(25.0f))
                .body("monitors[0].restarts", org.hamcrest.Matchers.is(1))
                .body("cause", containsString("web のCPU不足が有力"));
        // 最大ユーザー数の上限は、設定で変えられる
        api().body(Map.of("maxUsers", 5)).put("/api/features").then().statusCode(204);
        api().body(config).post("/api/run").then().statusCode(400).body(containsString("上限は 5 人"));
        api().body(Map.of("maxUsers", 200000)).put("/api/features").then().statusCode(400);
        api().body(Map.of("midIncreases", List.of(10, 20, 30, 40, 50))).put("/api/features").then().statusCode(204);
        api().body(Map.of("midIncreases", List.of(50, 20, 30, 40, 50))).put("/api/features").then().statusCode(400);
        api().body(Map.of("midIncreases", List.of(10))).put("/api/features").then().statusCode(400);
        api().body(Map.of("allLeaveSeconds", 3)).put("/api/features").then().statusCode(400);
        api().body(Map.of("lossTarget", "other")).put("/api/features").then().statusCode(400);
        api().body(Map.of("maxUsers", 2000)).put("/api/features").then().statusCode(204);
        // スパイクテスト：ふだん → 急増 → ふだん の3区間を流し、すべて目標内なら急増の人数まで使える
        config.put("mode", "spike");
        config.put("soakSeconds", 0);
        api().body(config).post("/api/run").then().statusCode(400);
        config.put("soakSeconds", 2);
        var spikeId = api().body(config).post("/api/run").then().statusCode(200).extract().jsonPath().getString("id");
        for (int i = 0; i < 100 && !api().get("/api/run").jsonPath().getBoolean("finished"); i++) {
            Thread.sleep(200);
        }
        api().get("/api/reports/" + spikeId).then().statusCode(200)
                .body("stages.phase", org.hamcrest.Matchers.contains("ふだん", "急増", "戻した後"))
                .body("stages.users", org.hamcrest.Matchers.contains(2, 6, 2))
                .body("passed", org.hamcrest.Matchers.is(true)).body("comfortableUsers", org.hamcrest.Matchers.is(6));
        api().delete("/api/targets/" + targetId).then().statusCode(204);
        var withMetrics = new java.util.HashMap<String, Object>(target);
        withMetrics.put("metricsPort", 8080);
        api().body(withMetrics).post("/api/targets/check").then().statusCode(200)
                .body("[0].jvm.threads", org.hamcrest.Matchers.is(30.0f));
        withMetrics.put("metricsPath", "/q/../secret");
        api().body(withMetrics).post("/api/targets/check").then().statusCode(400);
        export(runId, "csv").body(containsString("users,seconds"));
        export(runId, "html").body(containsString("合格"));
        export(runId, "junit").body(containsString("failures=\"0\""));
    }

    @Test
    void findsTheLimit() throws InterruptedException {
        var scenario = Map.of("name", "capacity", "baseUrl", origin, "steps", List.of(Map.of("name", "get", "method",
                "GET", "path", "/capacity", "headers", Map.of("X-VU", "${vu}"), "thinkMinMs", 100, "thinkMaxMs", 200)));
        var id = api().body(scenario).post("/api/scenarios").then().statusCode(200).extract().jsonPath()
                .getString("id");
        var config = new java.util.HashMap<String, Object>(Map.of("scenarioId", id, "startUsers", 8, "maxUsers", 48,
                "minIncrement", 8, "maxIncrement", 8, "stepSeconds", 3, "seed", 1, "goalP95Seconds", 0.15,
                "maxErrorPercent", 1.0, "targetUsers", 16));
        config.putAll(Map.of("autoStop", true, "consent", true, "mode", "limit", "precision", 2, "repeats", 2,
                "cooldownSeconds", 2));
        var runId = api().body(config).post("/api/run").then().statusCode(200).extract().jsonPath().getString("id");
        api().body(Map.of("users", 5)).post("/api/run/control").then().statusCode(409);
        for (int i = 0; i < 400 && !api().get("/api/run").jsonPath().getBoolean("finished"); i++) {
            Thread.sleep(200);
        }
        var report = api().get("/api/reports/" + runId).then().statusCode(200).extract().jsonPath();
        var rounds = report.getList("limit.rounds", Integer.class);
        assertEquals(2, rounds.size(), report.getString("stages"));
        assertTrue(rounds.stream().allMatch(r -> r >= 20 && r <= 23), rounds + " " + report.getString("stages"));
        assertTrue(report.getBoolean("limit.complete"));
        assertTrue(report.getBoolean("passed"));
        assertEquals("限界の測定が終了", report.getString("stopReason"));
    }

    @Test
    void countsSlowRequestsInTheStageThatSentThem() throws InterruptedException {
        var scenario = Map.of("name", "stuck", "baseUrl", origin, "steps",
                List.of(Map.of("name", "get", "method", "GET", "path", "/stuck")));
        var id = api().body(scenario).post("/api/scenarios").then().statusCode(200).extract().jsonPath()
                .getString("id");
        var config = new java.util.HashMap<String, Object>(Map.of("scenarioId", id, "startUsers", 2, "maxUsers", 6,
                "minIncrement", 2, "maxIncrement", 2, "stepSeconds", 1, "seed", 1, "goalP95Seconds", 5.0,
                "maxErrorPercent", 1.0, "targetUsers", 2));
        config.putAll(Map.of("autoStop", false, "consent", true));
        var runId = api().body(config).post("/api/run").then().statusCode(200).extract().jsonPath().getString("id");
        for (int i = 0; i < 100 && !api().get("/api/run").jsonPath().getBoolean("finished"); i++) {
            Thread.sleep(200);
        }
        // 返ってくるのは次の段に入ってからだが、送った段のエラーになる
        var report = api().get("/api/reports/" + runId).then().statusCode(200).extract().jsonPath();
        assertEquals(2, report.getInt("breakUsers"), report.getString("stages"));
        assertEquals(2, report.getList("stages.users", Integer.class).get(0));
        // 目標時間を超えても返らないまま終わった分は、成功に数えず「未返答」にする
        config.putAll(Map.of("maxUsers", 2, "goalP95Seconds", 0.2));
        var cutId = api().body(config).post("/api/run").then().statusCode(200).extract().jsonPath().getString("id");
        for (int i = 0; i < 100 && !api().get("/api/run").jsonPath().getBoolean("finished"); i++) {
            Thread.sleep(200);
        }
        var cut = api().get("/api/reports/" + cutId).then().statusCode(200).extract().jsonPath();
        assertTrue(cut.getLong("stages[0].unanswered") > 0, cut.getString("stages"));
        assertEquals(false, cut.getBoolean("stages[0].ok"));
    }

    @Test
    void asksBrowsersToRevalidateTheScreen() {
        given().get("/app.js").then().statusCode(200).header("Cache-Control", "no-cache");
    }

    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "gangi.kube.url")
    String kubeUrl;

    @Test
    void registersAnotherClusterFromTheScreen() throws IOException {
        var cluster = Map.of("url", kubeUrl, "token", "test.token", "ca", "");
        api().body(cluster).put("/api/clusters/site-a").then().statusCode(204);
        api().get("/api/clusters/registered").then().statusCode(200).body("name", org.hamcrest.Matchers.contains("site-a"))
                .body(org.hamcrest.Matchers.not(containsString("test.token")));
        api().get("/api/clusters").then().body("$", org.hamcrest.Matchers.hasItem("site-a"));
        var file = java.nio.file.Path.of("target/test-data/clusters/site-a.json");
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(
                java.nio.file.Files.getPosixFilePermissions(file)));
        api().body(Map.of("namespace", "secured")).post("/api/clusters/site-a/check").then().statusCode(200)
                .body("pods", org.hamcrest.Matchers.is(2));
        // 保存済みのトークンは、別の接続先には使い回さない
        api().body(Map.of("url", "https://evil.test", "token", "", "ca", "")).put("/api/clusters/site-a").then()
                .statusCode(400);
        api().body(Map.of("url", "http://example.org", "token", "x", "ca", "")).put("/api/clusters/site-b").then()
                .statusCode(400);
        api().body(Map.of("url", kubeUrl, "token", "x", "ca", "not a cert")).put("/api/clusters/site-b").then()
                .statusCode(400);
        api().delete("/api/clusters/site-a").then().statusCode(204);
    }

    @Test
    void registersWhatWasRecordedOnTheScreen() {
        api().body(Map.of("name", "x", "url", "https://example.org/")).post("/api/record/start").then().statusCode(400);
        api().body(Map.of("name", "recorded", "url", "http://localhost:1/")).post("/api/record/start").then()
                .statusCode(204);
        var id = api().post("/api/record/finish").then().statusCode(200)
                .body("scenario.name", org.hamcrest.Matchers.is("recorded"))
                .body(org.hamcrest.Matchers.not(containsString("hunter2")))
                .extract().<String>path("scenario.id");
        api().delete("/api/scenarios/" + id).then().statusCode(204);
        // 画面転送は、切符と送信元が合わないと開けない
        var ticket = api().post("/api/record/ticket").then().statusCode(200).extract().<String>path("ticket");
        given().header("Origin", "http://evil.test").get("/record/screen?ticket=" + ticket).then().statusCode(403);
        given().get("/record/screen?ticket=" + ticket).then().statusCode(403);
    }

    @Test
    void suggestsValuesToCarryOver() {
        var steps = new java.util.ArrayList<Step>();
        java.util.function.BiConsumer<String, String> add = (path, body) -> steps.add(new Step("s", "POST", path,
                Map.of(), body, "200", "", new java.util.ArrayList<>(), 0, 0));
        add.accept("/login", "user=taro2026");
        add.accept("/cart", "{\"sessionId\":\"AB12CD34\",\"user\":\"taro2026\"}");
        add.accept("/orders/98765?form=ff00aa11", "{\"id\":\"123e4567-e89b-12d3-a456-426614174000\"}");
        var found = Correlator.find(steps, List.of(
                new Correlator.Response("{\"data\":[{\"sessionId\":\"AB12CD34\"}],\"user\":\"taro2026\"}", null),
                new Correlator.Response("<input name=\"form\" value=\"ff00aa11\"><a href=\"/orders/98765\">", null),
                new Correlator.Response("", null)));
        var summary = found.stream().map(c -> c.step() + " " + c.source() + " " + c.type() + " " + c.value()).toList();
        assertEquals(List.of("1 0 json AB12CD34", "2 1 regex 98765", "2 1 regex ff00aa11",
                "2 -1 uuid 123e4567-e89b-12d3-a456-426614174000"), summary);
        assertEquals("data.0.sessionId", found.get(0).expr());
    }

    @Test
    void offersOnlyEarlierRunsOfTheSameScenarioAsBaselines() throws IOException {
        var dir = java.nio.file.Path.of("target/test-data/reports");
        java.nio.file.Files.createDirectories(dir);
        var reports = Map.of("base-old", "s1 2026-01-01T00:00:00Z", "base-new", "s1 2026-01-02T00:00:00Z",
                "base-other", "s2 2026-01-01T00:00:00Z");
        for (var e : reports.entrySet()) {
            var part = e.getValue().split(" ");
            java.nio.file.Files.writeString(dir.resolve(e.getKey() + ".json"),
                    "{\"id\":\"" + e.getKey() + "\",\"scenarioName\":\"n\",\"baseUrl\":\"http://localhost\",\"startedAt\":\""
                            + part[1] + "\",\"durationSeconds\":1,\"config\":{\"scenarioId\":\"" + part[0]
                            + "\",\"startUsers\":1,\"maxUsers\":1,\"minIncrement\":1,\"maxIncrement\":1,\"stepSeconds\":1,\"seed\":1,"
                            + "\"goalP95Seconds\":1,\"maxErrorPercent\":1,\"targetUsers\":1,\"autoStop\":true,\"consent\":true},"
                            + "\"passed\":true,\"comfortableUsers\":1,\"peakRps\":1,\"peakRpsUsers\":1,\"breakUsers\":0,"
                            + "\"generatorCpuPercent\":0,\"stages\":[],\"steps\":[],\"series\":[],\"errors\":{}}");
        }
        api().get("/api/reports/base-new/baselines").then().statusCode(200)
                .body("id", org.hamcrest.Matchers.contains("base-old"));
        export("base-new", "html").body(containsString("base-old"))
                .body(containsString("window.gangiFeatures = {"));
        for (var name : reports.keySet()) {
            java.nio.file.Files.delete(dir.resolve(name + ".json"));
        }
    }

    @jakarta.inject.Inject
    Schedules schedules;

    @Test
    void runsScheduleOnceAtTheChosenTime() {
        var config = new RunConfig("no-such-scenario", 1, 1, 1, 1, 1, 1, 1, 1, 1, true, true, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null);
        // 定期実行で始めたときだけ、印が付く
        org.junit.jupiter.api.Assertions.assertFalse(config.scheduled());
        org.junit.jupiter.api.Assertions.assertTrue(config.startedBySchedule(true).scheduled());
        var base = new Report("x", "n", "http://localhost", "2026-01-01T00:00:00Z", 1, config, true, "", 1, 1, 1, 0,
                0, List.of(), List.of(), List.of(), Map.of(), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> schedules.create(base, List.of(1), "09:00", "UTC", false));
        assertThrows(IllegalArgumentException.class, () -> schedules.create(base, List.of(8), "09:00", "UTC", true));
        // 2026-01-05 は月曜。東京の 09:00 は UTC の 00:00
        var s = schedules.create(base, List.of(1), "09:00", "Asia/Tokyo", true);
        schedules.tick(java.time.Instant.parse("2026-01-04T23:59:00Z"));
        schedules.tick(java.time.Instant.parse("2026-01-06T00:01:00Z"));
        assertEquals(null, schedules.all().getFirst().lastDate());
        schedules.tick(java.time.Instant.parse("2026-01-05T00:01:00Z"));
        var fired = schedules.all().getFirst();
        assertEquals("2026-01-05", fired.lastDate());
        assertEquals("2026-01-05T09:01 開始できませんでした: シナリオか監視対象が削除されています", fired.lastMessage());
        schedules.tick(java.time.Instant.parse("2026-01-05T00:02:00Z"));
        assertEquals(fired, schedules.all().getFirst());
        schedules.delete(s.id());
    }

    @Test
    void judgesEachStepByItsOwnGoal() throws Exception {
        var fast = new Step("fast", "GET", "/", Map.of(), null, "200", "", List.of(), 10, 20, 5.0);
        var strict = new Step("strict", "GET", "/", Map.of(), null, "200", "", List.of(), 10, 20, 0.000001);
        var scenario = api().body(new Scenario(null, "goals", origin, List.of(fast, strict), "", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        api().body(Map.ofEntries(Map.entry("scenarioId", scenario), Map.entry("startUsers", 1), Map.entry("maxUsers", 1),
                Map.entry("minIncrement", 1), Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 2),
                Map.entry("seed", 1), Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1),
                Map.entry("targetUsers", 1), Map.entry("autoStop", true), Map.entry("consent", true)))
                .post("/api/run").then().statusCode(200);
        var report = awaitReport(api().get("/api/run").then().extract().path("id"));
        assertEquals(false, report.passed());
        assertEquals("strict", report.stages().getFirst().over());
        assertEquals(5.0, report.steps().getFirst().goalSeconds());
    }

    private Report awaitReport(String id) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            var response = api().get("/api/reports/" + id);
            if (response.statusCode() == 200) {
                return response.as(Report.class);
            }
            Thread.sleep(200);
        }
        throw new AssertionError("レポートができません");
    }

    @Test
    void judgesByTheChosenPercentile() {
        var scenario = api().body(new Scenario(null, "p90", origin, List.of(new Step("a", "GET", "/",
                Map.of(), null, "200", "", List.of(), 10, 20)), "", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        var body = new java.util.HashMap<String, Object>(Map.ofEntries(Map.entry("scenarioId", scenario),
                Map.entry("startUsers", 1), Map.entry("maxUsers", 1), Map.entry("minIncrement", 1),
                Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 2), Map.entry("seed", 1),
                Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1), Map.entry("targetUsers", 1),
                Map.entry("autoStop", true), Map.entry("consent", true)));
        body.put("percentile", 50);
        api().body(body).post("/api/run").then().statusCode(400);
        body.put("percentile", 90);
        api().body(body).post("/api/run").then().statusCode(200);
        try {
            var report = awaitReport(api().get("/api/run").then().extract().path("id"));
            assertEquals(90, report.config().percentile());
            assertEquals(true, report.stages().getFirst().p90Ms() != null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void stopsAtTheRequestedDuration() throws InterruptedException {
        var scenario = api().body(new Scenario(null, "deadline", origin, List.of(new Step("a", "GET", "/",
                Map.of(), null, "200", "", List.of(), 10, 20)), "", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        api().body(Map.ofEntries(Map.entry("scenarioId", scenario), Map.entry("startUsers", 1), Map.entry("maxUsers", 1),
                Map.entry("minIncrement", 1), Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 60),
                Map.entry("seed", 1), Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1),
                Map.entry("targetUsers", 1), Map.entry("autoStop", true), Map.entry("consent", true),
                Map.entry("maxSeconds", 2))).post("/api/run").then().statusCode(200);
        var report = awaitReport(api().get("/api/run").then().extract().path("id"));
        assertEquals("指定した完了時間になったので終了", report.stopReason());
        assertEquals(true, report.durationSeconds() <= 5);
    }

    @Test
    void mixesScenariosByWeight() throws InterruptedException {
        var ids = new java.util.ArrayList<String>();
        for (var name : List.of("A", "B")) {
            ids.add(api().body(new Scenario(null, name, origin, List.of(new Step("get", "GET", "/",
                    Map.of(), null, "200", "", List.of(), 10, 20)), "", null))
                    .post("/api/scenarios").then().statusCode(200).extract().<String>path("id"));
        }
        var body = new java.util.HashMap<String, Object>(Map.ofEntries(Map.entry("scenarioId", ids.get(0)),
                Map.entry("startUsers", 3), Map.entry("maxUsers", 3), Map.entry("minIncrement", 1),
                Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 3), Map.entry("seed", 1),
                Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1), Map.entry("targetUsers", 1),
                Map.entry("autoStop", true), Map.entry("consent", true)));
        body.put("mix", List.of(Map.of("scenarioId", ids.get(0), "weight", 50), Map.of("scenarioId", ids.get(0),
                "weight", 50)));
        api().body(body).post("/api/run").then().statusCode(400);
        body.put("mix", List.of(Map.of("scenarioId", ids.get(0), "weight", 70), Map.of("scenarioId", ids.get(1),
                "weight", 30)));
        api().body(body).post("/api/run").then().statusCode(200);
        var report = awaitReport(api().get("/api/run").then().extract().path("id"));
        assertEquals("A 70% + B 30%", report.scenarioName());
        assertEquals(List.of("A：get", "B：get"), report.steps().stream().map(StepStat::name).toList());
        assertEquals(true, report.steps().stream().allMatch(step -> step.requests() > 0));
        assertEquals(List.of(70, 30), report.scenarios().stream().map(ScenarioStat::weight).toList());
        assertEquals(true, report.scenarios().stream().allMatch(x -> x.runs() > 0 && x.failed() == 0));
    }

    @Test
    void skipsThinkingTimeWhenTurnedOff() throws InterruptedException {
        var scenario = api().body(new Scenario(null, "nothink", origin, List.of(new Step("get", "GET", "/",
                Map.of(), null, "200", "", List.of(), 30_000, 30_000)), "", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        api().body(Map.ofEntries(Map.entry("scenarioId", scenario), Map.entry("startUsers", 1), Map.entry("maxUsers", 1),
                Map.entry("minIncrement", 1), Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 3),
                Map.entry("seed", 1), Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1),
                Map.entry("targetUsers", 1), Map.entry("autoStop", true), Map.entry("consent", true),
                Map.entry("thinking", false))).post("/api/run").then().statusCode(200);
        var report = awaitReport(api().get("/api/run").then().extract().path("id"));
        // 30秒の待ちを入れていたら、3秒の間に送れるのは1件だけ
        assertEquals(true, report.total().requests() > 5);
    }

    @Test
    void measuresDataArrivalPerProduct() throws InterruptedException {
        var ok = new Arrival("found", "/", "", null, 3, 2.0, 0.0, false);
        var never = new Arrival("lost", "/", "no-such-text-anywhere", null, 1, 2.0, 0.0, false);
        var scenario = api().body(new Scenario(null, "arrival", origin, List.of(
                new Step("a", "GET", "/", Map.of(), null, "200", "", List.of(), 100, 100, null, ok),
                new Step("b", "GET", "/", Map.of(), null, "200", "", List.of(), 100, 100, null, never)), "",
                null)).post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        api().body(Map.ofEntries(Map.entry("scenarioId", scenario), Map.entry("startUsers", 2), Map.entry("maxUsers", 2),
                Map.entry("minIncrement", 1), Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 3),
                Map.entry("seed", 1), Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1),
                Map.entry("targetUsers", 1), Map.entry("autoStop", true), Map.entry("consent", true)))
                .post("/api/run").then().statusCode(200);
        var report = awaitReport(api().get("/api/run").then().extract().path("id"));
        var found = report.products().get(0);
        var lost = report.products().get(1);
        assertEquals(true, found.passed() && found.arrived() > 0 && found.lost() == 0);
        assertEquals(true, !lost.passed() && lost.arrived() == 0 && lost.lost() > 0);
        assertEquals(false, report.passed());
    }

    @Test
    void refusesArrivalChecksOutsideRegisteredDomains() {
        for (var url : List.of("http://example.org/api", "http://${host}/api")) {
            api().body(new Scenario(null, "bad", origin, List.of(new Step("a", "GET", "/", Map.of(), null,
                    "200", "", List.of(), 0, 0, null, new Arrival("p", url, "", null, 3, 2.0, 0.0, false))), "",
                    null)).post("/api/scenarios").then().statusCode(400);
        }
    }

    @Test
    void readsListBoxChoices() {
        var found = Choices.parse("<select name=\"item\"><option value=\"\">選択</option>"
                + "<option value=\"D-100\">小型</option><option value='D-200'>撮影 &amp; 配送</option></select>");
        assertEquals("item", found.get(0).name());
        assertEquals(List.of("D-100", "D-200"), found.get(0).options().stream().map(Choices.Option::value).toList());
        assertEquals("撮影 & 配送", found.get(0).options().get(1).label());
    }

    @Test
    void checksDataContracts() {
        var json = new SchemaCheck("{\"type\":\"object\",\"required\":[\"id\",\"qty\"],"
                + "\"properties\":{\"qty\":{\"type\":\"integer\"}}}");
        assertEquals(List.of(), json.check("{\"data\":[{\"id\":\"a\",\"qty\":1}]}", "data.0"));
        assertEquals(2, json.check("{\"qty\":\"1\"}", "").size());
        var avro = new SchemaCheck("{\"type\":\"record\",\"name\":\"O\",\"fields\":["
                + "{\"name\":\"id\",\"type\":\"string\"},{\"name\":\"note\",\"type\":[\"null\",\"string\"],\"default\":null}]}");
        assertEquals(List.of(), avro.check("{\"id\":\"a\"}", ""));
        assertEquals(1, avro.check("{\"note\":\"x\"}", "").size());
    }

    @Test
    void readsOldSingleLagAsList() throws Exception {
        var mapper = new tools.jackson.databind.ObjectMapper();
        var old = mapper.readValue("{\"startUsers\":1,\"maxUsers\":1,\"minIncrement\":1,\"maxIncrement\":1,\"stepSeconds\":1,\"seed\":1,\"goalP95Seconds\":1,\"maxErrorPercent\":1,\"targetUsers\":1,\"autoStop\":true,\"consent\":true,\"lag\":{\"url\":\"http://x/metrics\"}}",
                RunConfig.class);
        assertEquals(List.of("http://x/metrics"), old.lags().stream().map(Lag::url).toList());
        assertEquals(null, old.lag());
    }

    @Test
    void readsKafkaExporterLag() {
        var config = new Lag("http://x/metrics", null, "orders", null, null, null);
        var values = LagMonitor.parse("# HELP x\n"
                + "kafka_consumergroup_lag{consumergroup=\"orders-api\",topic=\"in\",partition=\"0\"} 3\n"
                + "kafka_consumergroup_lag{consumergroup=\"orders-api\",topic=\"in\",partition=\"1\"} 4\n"
                + "kafka_consumergroup_lag{consumergroup=\"other\",topic=\"in\",partition=\"0\"} 9\n", config);
        assertEquals(List.of(7L), List.copyOf(values.values()));
    }

    @Test
    void measuresHopsContractsLagAndOtherDomains() throws InterruptedException {
        var arrival = new Arrival("p", "/", "", null, 3, 5.0, 0.0, false,
                List.of(new Hop("B", "/", "")), "/", "");
        var load = api().body(new Scenario(null, "load", origin, List.of(new Step("a", "GET", "/", Map.of(),
                null, "200", "", List.of(), 100, 100, null, arrival)), "", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        var other = api().body(new Scenario(null, "other", origin, List.of(new Step("b", "GET", "/",
                Map.of(), null, "200", "", List.of(), 500, 500)), "", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        var body = new java.util.HashMap<String, Object>(Map.ofEntries(Map.entry("scenarioId", load),
                Map.entry("startUsers", 1), Map.entry("maxUsers", 1), Map.entry("minIncrement", 1),
                Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 3), Map.entry("seed", 1),
                Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1), Map.entry("targetUsers", 1),
                Map.entry("autoStop", true), Map.entry("consent", true)));
        body.put("watchIds", List.of(other));
        body.put("baselineSeconds", 5);
        body.put("lags", List.of(Map.of("name", "A", "url", origin + "/", "maxLag", 0),
                Map.of("name", "B", "url", origin + "/")));
        api().body(body).post("/api/run").then().statusCode(200);
        var report = awaitReport(api().get("/api/run").then().extract().path("id"));
        var product = report.products().get(0);
        assertEquals(List.of("B", "到着先"), product.hops().stream().map(HopStat::name).toList());
        // スキーマではない応答を指定したので、契約の違反になる
        assertEquals(true, product.contract() && product.violations() > 0);
        var watch = report.watches().get(0);
        assertEquals(true, watch.baselineRequests() > 0 && watch.loadRequests() > 0);
        // 指標の無い応答なので、ラグは取得できず不合格
        assertEquals(List.of("A", "B"), report.lags().stream().map(LagResult::name).toList());
        // 上限を決めた監視先だけが不合格
        assertEquals(List.of(false, true), report.lags().stream().map(LagResult::passed).toList());
    }

    @Test
    void checksDiskSettings() {
        var queries = DiskMonitor.queries(new Disk("1", "d", "http://x", "shop", "db", null, null));
        assertEquals(true, queries.get("usage").contains("persistentvolumeclaim=~\".*db.*\""));
        var disk = new java.util.HashMap<String, Object>(Map.of("name", "d", "url", origin, "namespace", "shop"));
        disk.put("authorization", "Bearer literal-value");
        api().body(disk).post("/api/disks").then().statusCode(400);
        disk.put("authorization", "");
        disk.put("namespace", "shop\"}");
        api().body(disk).post("/api/disks").then().statusCode(400);
    }

    @Test
    void renamesAndDeletesReports() throws InterruptedException {
        var scenario = api().body(new Scenario(null, "rename", origin, List.of(new Step("a", "GET", "/",
                Map.of(), null, "200", "", List.of(), 100, 100)), "", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        api().body(Map.ofEntries(Map.entry("scenarioId", scenario), Map.entry("startUsers", 1), Map.entry("maxUsers", 1),
                Map.entry("minIncrement", 1), Map.entry("maxIncrement", 1), Map.entry("stepSeconds", 1),
                Map.entry("seed", 1), Map.entry("goalP95Seconds", 10), Map.entry("maxErrorPercent", 1),
                Map.entry("targetUsers", 1), Map.entry("autoStop", true), Map.entry("consent", true)))
                .post("/api/run").then().statusCode(200);
        var id = awaitReport(api().get("/api/run").then().extract().path("id")).id();
        api().body(Map.of("title", "改修前")).put("/api/reports/" + id + "/title").then().statusCode(200);
        assertEquals("改修前", api().get("/api/reports/" + id).then().extract().path("title"));
        api().delete("/api/reports/" + id).then().statusCode(204);
        api().get("/api/reports/" + id).then().statusCode(404);
    }

    @Test
    void readsAiReviews() {
        var review = AiReview.parse("<think>考え中</think>```json\n{\"evaluation\":\"良好\",\"issues\":[],"
                + "\"actions\":[{\"priority\":\"高\",\"title\":\"再実行\",\"detail\":\"d\",\"expected\":\"e\"}]}\n```", "m");
        assertEquals("良好", review.evaluation());
        assertEquals("再実行", review.actions().get(0).title());
        assertEquals("形が違う回答", AiReview.parse("形が違う回答", "m").evaluation());
        api().body(Map.of("url", origin, "model", "m", "authorization", "Bearer literal-value"))
                .put("/api/ai").then().statusCode(400);
    }

    @Test
    void judgesTrends() {
        var series = java.util.stream.IntStream.range(0, 200)
                .mapToObj(i -> new Point(i, 1 + i / 10, 0, 1, 0, 0.0, 0.0, 0.0, 0.0, 0.0, null, null, null, null)).toList();
        var rising = java.util.stream.IntStream.range(0, 30)
                .mapToObj(i -> new TrendPoint(i * 5, 50 + i * 0.1)).toList();
        var full = Trends.capacity("pvc", rising, 80, series);
        assertEquals("warn", full.level());
        assertEquals(23, full.minutesToLimit());
        assertEquals("人数に比例", Trends.load("w", "MiB/秒", rising, series).judgement());
        var flat = java.util.stream.IntStream.range(0, 30).mapToObj(i -> new TrendPoint(i * 5, 40)).toList();
        assertEquals("横ばい", Trends.memory("m", flat, series).judgement());
        assertEquals("unknown", Trends.capacity("pvc", rising.subList(0, 4), 80, series).level());
    }

    @Test
    void judgesConnectTime() {
        var flat = ConnectProbe.summarize(java.util.List.of("shop:443"), java.util.List.of(
                new ConnectProbe.Sample(0, 10, 2), new ConnectProbe.Sample(3, 80, 3)), 2, 0, 0);
        assertEquals(2.0, flat.lowMs());
        assertEquals(false, flat.changed());
        var grown = ConnectProbe.summarize(java.util.List.of("shop:443"), java.util.List.of(
                new ConnectProbe.Sample(0, 10, 2), new ConnectProbe.Sample(3, 80, 40)), 2, 0, 0);
        assertEquals(true, grown.changed());
    }

    @Test
    void thinsLongRuns() {
        var points = java.util.stream.IntStream.range(0, 10_000)
                .mapToObj(i -> new Point(i, 5, i == 4321 ? 900 : 10, 2, 0, 5.0, 4.0, 12.0, 8.0, 1.0, 7, 3, 1.0, 0.5)).toList();
        var thin = Thinning.series(points);
        assertEquals(true, thin.size() <= Thinning.LIMIT);
        assertEquals(900.0, thin.stream().mapToDouble(Point::p95Ms).max().orElse(0));
        assertEquals(7, thin.getFirst().connections());
        // /proc/net/tcp の1行。相手のポート 0x1F98 は 8088、状態 01 が接続中
        var line = "  0: 0100007F:C350 0100007F:1F98 01 00000000:00000000";
        assertTrue(Connections.established(line, java.util.Set.of(8088)));
        assertEquals(false, Connections.established(line.replace(" 01 ", " 06 "), java.util.Set.of(8088)));
    }

    static ValidatableResponse export(String id, String format) {
        return api().get("/api/reports/" + id + "/export?format=" + format).then().statusCode(200);
    }

    @Test
    void refusesOtherHostsAndCrossSitePosts() {
        var guard = new TargetGuard();
        guard.allowed = List.of("localhost", "*.apps.example.com");
        guard.checkBase("https://shop.apps.example.com");
        assertThrows(IllegalArgumentException.class, () -> guard.checkBase("https://example.org"));
        assertThrows(IllegalArgumentException.class, () -> guard.checkBase("http://localhost@evil.test"));
        assertThrows(RuntimeException.class,
                () -> TargetGuard.resolve(URI.create("http://localhost:8080"), "@evil.test/"));
        given().contentType(ContentType.JSON).body("{}").post("/api/run").then().statusCode(403);
    }

    @Test
    void registersAndRemovesTargetHosts() {
        api().body(Map.of("host", "shop.example.net", "consent", false)).post("/api/hosts").then().statusCode(400);
        api().body(new Scenario(null, "x", "https://unregistered.example", List.of(new Step("a", "GET", "/",
                Map.of(), null, "200", "", List.of(), 10, 20)), "", null)).post("/api/scenarios").then().statusCode(400);
        for (var bad : List.of("*", "*.com", "a b", "http://")) {
            api().body(Map.of("host", bad, "consent", true)).post("/api/hosts").then().statusCode(400);
        }
        api().body(Map.of("host", "https://Shop.Example.net/path", "note", "demo", "consent", true))
                .post("/api/hosts").then().statusCode(200);
        var scenario = new Scenario(null, "host", "https://shop.example.net", List.of(new Step("a", "GET",
                "/", Map.of(), null, "200", "", List.of(), 10, 20)), "", null);
        var id = api().body(scenario).post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        api().delete("/api/hosts/localhost").then().statusCode(400);
        api().delete("/api/hosts/shop.example.net").then().statusCode(204);
        // 削除したホストには、試し実行でも送らない
        api().post("/api/scenarios/" + id + "/try").then().statusCode(400);
    }

    @Test
    void previewsEachCsvRow() {
        var step = new Step("a", "GET", "/?q=${word}&id=${orderId}", Map.of("Authorization", "Bearer x"), null,
                "200", "", List.of(), 10, 20);
        var id = api().body(new Scenario(null, "pv", origin, List.of(step), "word\nfirst\na b", null))
                .post("/api/scenarios").then().statusCode(200).extract().<String>path("id");
        var dry = api().body(Map.of("row", 1, "send", false)).post("/api/scenarios/" + id + "/preview")
                .then().statusCode(200).extract().jsonPath();
        assertEquals(2, dry.getInt("rowCount"));
        assertEquals(origin + "/?q=a+b&id=${orderId}", dry.getString("steps[0].url"));
        assertEquals("••••", dry.getString("steps[0].headers.Authorization"));
        api().body(Map.of("row", 2, "send", false)).post("/api/scenarios/" + id + "/preview").then().statusCode(400);
        // 取り出していない値があるので、実行するとそのステップは失敗として返る
        var run = api().body(Map.of("row", 0, "send", true)).post("/api/scenarios/" + id + "/preview")
                .then().statusCode(200).extract().jsonPath();
        assertEquals(false, run.getBoolean("steps[0].ok"));
        // 送れなかったステップには、描く画面が無い
        assertEquals(null, run.getString("steps[0].page"));
    }

    @Test
    void preparesReplayWithCsvValues() {
        var step = new Step("a", "POST", "/o?q=${word}", Map.of("Content-Type",
                "application/x-www-form-urlencoded", "Cookie", "a=b"), "name=${word}&id=${orderId}", "201", "",
                List.of(), 10, 20);
        var scenario = new Scenario("x", "r", "http://localhost:1/", List.of(step), "word\na b", null);
        var prepared = Preview.replay(scenario, Preview.vars(Csv.parse(scenario.csv()), 0)).getFirst();
        assertEquals("http://localhost:1/o?q=a+b", prepared.get("url"));
        assertEquals("name=a+b&id=${orderId}", prepared.get("body"));
        assertEquals(Map.of("Content-Type", "application/x-www-form-urlencoded"), prepared.get("headers"));
    }

    @Test
    void masksReplayedResults() {
        var node = new tools.jackson.databind.ObjectMapper().readTree("""
                {"name":"a","method":"GET","url":"http://localhost/","headers":{"cookie":"s=1","accept":"*/*"},
                 "status":200,"ms":12.345,"ok":true,"html":true,"response":"<p>x</p>"}""");
        var step = Preview.replayed(node);
        assertEquals("••••", step.headers().get("cookie"));
        assertEquals("*/*", step.headers().get("accept"));
        assertEquals("<p>x</p>", step.page());
    }

    @Test
    void readsHostNameFromAnyForm() {
        for (var input : List.of("localhost:8088", "http://localhost:8088/order?a=1", " LocalHost/ ")) {
            assertEquals("localhost", TargetGuard.hostOf(input));
        }
        assertEquals("*.apps.example.com", TargetGuard.hostOf("*.apps.example.com"));
        assertThrows(IllegalArgumentException.class, () -> TargetGuard.hostOf("http://user@evil.test"));
    }

    @Test
    void sameSeedGivesSamePlan() {
        var levels = LevelPlan.levels(10, 200, 10, 40, 7);
        assertEquals(levels, LevelPlan.levels(10, 200, 10, 40, 7));
        assertEquals(200, levels.getLast());
        for (int i = 1; i < levels.size() - 1; i++) {
            int step = levels.get(i) - levels.get(i - 1);
            assertTrue(step >= 10 && step <= 40);
        }
    }
}
