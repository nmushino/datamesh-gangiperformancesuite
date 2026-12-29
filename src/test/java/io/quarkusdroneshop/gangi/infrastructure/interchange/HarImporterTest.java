package io.quarkusdroneshop.gangi.infrastructure.interchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.quarkusdroneshop.gangi.domain.scenario.Extract;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class HarImporterTest {
    @Test
    void pollingUntilItIsReadyBecomesOneStep() {
        var har = new ObjectMapper().readTree("{\"log\":{\"entries\":["
                + String.join(",", entry("GET", "http://localhost:8092/api/orders/1", 404, ""),
                        entry("GET", "http://localhost:8092/api/orders/1", 404, ""),
                        entry("GET", "http://localhost:8092/api/orders/1", 200, ""),
                        entry("GET", "http://localhost:8092/api/orders/2", 404, "")) + "]}}");
        var result = HarImporter.parse(har, true, true, true);
        assertEquals(java.util.List.of("200", "404"),
                result.steps().stream().map(Step::expectStatus).toList());
        assertEquals("2 GET /api/orders/2", result.steps().get(1).name());
    }

    @Test
    void passwordsInTheBodyBecomeCsvColumns() {
        var har = new ObjectMapper().readTree("{\"log\":{\"entries\":[" + entry("POST",
                "http://localhost:8088/login", 200, header("Content-Type", "application/x-www-form-urlencoded")) + "]}}");
        ((tools.jackson.databind.node.ObjectNode) har.path("log").path("entries").get(0).path("request"))
                .putObject("postData").put("text", "username=demo&password=dummy-value&api_key=dummy-value&user_pwd=dummy-value");
        var result = HarImporter.parse(har, true, true, true);
        assertEquals("username=demo&password=${password}&api_key=${secret.api_key}&user_pwd=${user_pwd}", result.steps().get(0).body());
        assertEquals(java.util.List.of("password", "user_pwd"), result.passwords());
    }

    private static String entry(String method, String url, int status, String headers) {
        return """
                {"request":{"method":"%s","url":"%s","headers":[%s]},"response":{"status":%d,"content":{},"headers":[]}}"""
                .formatted(method, url, headers, status);
    }

    private static String header(String name, String value) {
        return "{\"name\":\"" + name + "\",\"value\":\"" + value + "\"}";
    }

    @Test
    void keepsCustomHeadersAndWarnsAboutWhatIsLeftOut() {
        var har = new ObjectMapper().readTree("{\"log\":{\"entries\":[" + String.join(",",
                entry("GET", "http://localhost:8088/", 200, String.join(",", header("X-Tenant-Id", "t1"),
                        header("X-API-Key", "dummy-value"), header("User-Agent", "u"), header("sec-ch-ua", "c"),
                        header("Cookie", "a=b"))),
                entry("GET", "ws://localhost:8088/ws", 101, ""),
                entry("GET", "http://127.0.0.1:8088/other", 200, ""),
                entry("POST", "http://localhost:8088/upload", 200,
                        header("Content-Type", "multipart/form-data; boundary=x"))) + "]}}");
        var result = HarImporter.parse(har, true, true, true);
        var headers = result.steps().get(0).headers();
        assertEquals("t1", headers.get("X-Tenant-Id"));
        assertEquals("${secret.x_api_key}", headers.get("X-API-Key"));
        assertEquals(2, headers.size());
        assertFalse(headers.containsKey("Cookie"));
        var warnings = String.join("\n", result.warnings());
        assertTrue(warnings.contains("WebSocket"), warnings);
        assertTrue(warnings.contains("http://127.0.0.1:8088"), warnings);
        assertTrue(warnings.contains("POST /upload"), warnings);
    }

    @Test
    void carriesHiddenFieldsFromThePreviousPage() {
        var mapper = new ObjectMapper();
        var page = "<form><input type='hidden' name='formToken' value='t-123'>"
                + "<input value=\"42\" name=\"shortId\" type=\"hidden\">"
                + "<input type=\"hidden\" name=\"changed\" value=\"before\"></form>";
        var har = mapper.readTree("{\"log\":{\"entries\":["
                + "{\"request\":{\"method\":\"GET\",\"url\":\"http://localhost:8088/\",\"headers\":[]},"
                + "\"response\":{\"status\":200,\"headers\":[],\"content\":{\"text\":"
                + mapper.writeValueAsString(page) + "}}},"
                + "{\"request\":{\"method\":\"POST\",\"url\":\"http://localhost:8088/send\",\"headers\":["
                + header("Content-Type", "application/x-www-form-urlencoded") + "],"
                + "\"postData\":{\"text\":\"formToken=t-123&shortId=42&changed=after&typed=42\"}},"
                + "\"response\":{\"status\":200,\"headers\":[],\"content\":{}}}]}}");
        var steps = HarImporter.parse(har, true, true, true).steps();
        assertEquals("formToken=${formToken}&shortId=${shortId}&changed=after&typed=42", steps.get(1).body());
        assertEquals(2, steps.get(0).extracts().size());
        for (var extract : steps.get(0).extracts()) {
            var m = java.util.regex.Pattern.compile(extract.expr()).matcher(page);
            assertTrue(m.find(), extract.expr());
            assertEquals(extract.name().equals("shortId") ? "42" : "t-123", m.group(1));
        }
    }

    private static String exchange(ObjectMapper mapper, String url, int status, String requestHeaders,
            String responseHeaders, String mime, String text) {
        return "{\"request\":{\"method\":\"GET\",\"url\":\"" + url + "\",\"headers\":[" + requestHeaders
                + "]},\"response\":{\"status\":" + status + ",\"headers\":[" + responseHeaders
                + "],\"content\":{\"mimeType\":\"" + mime + "\",\"text\":" + mapper.writeValueAsString(text) + "}}}";
    }

    @Test
    void addsBasicAuthHeadingCheckAndCarriesTheLoginToken() {
        var mapper = new ObjectMapper();
        var base = "http://localhost:8088";
        var har = mapper.readTree("{\"log\":{\"entries\":[" + String.join(",",
                exchange(mapper, base + "/", 401, "", header("WWW-Authenticate", "Basic realm=x"), "text/plain", ""),
                exchange(mapper, base + "/", 200, "", "", "text/html", "<h1>ダミー店</h1>"),
                exchange(mapper, base + "/login", 200, "", "", "application/json",
                        "{\"data\":{\"access_token\":\"abcdef123456\"}}")) + "]}}");
        var result = HarImporter.parse(har, true, true, true);
        assertEquals(2, result.steps().size());
        assertEquals("ダミー店", result.steps().get(0).expectText());
        assertEquals("${secret.authorization}", result.steps().get(0).headers().get("Authorization"));

        var token = mapper.readTree("{\"log\":{\"entries\":[" + String.join(",",
                exchange(mapper, base + "/login", 200, "", "", "application/json",
                        "{\"data\":{\"access_token\":\"abcdef123456\"}}"),
                exchange(mapper, base + "/me", 200, header("Authorization", "Bearer abcdef123456"), "",
                        "text/plain", "ok")) + "]}}");
        var steps = HarImporter.parse(token, true, true, true).steps();
        assertEquals("Bearer ${access_token}", steps.get(1).headers().get("Authorization"));
        assertEquals("data.access_token", steps.get(0).extracts().get(0).expr());
    }

    @Test
    void acceptsJsonPathAndExplainsWrongExtracts() {
        assertEquals("data.items.0.id", ScenarioClient.dotted("$.data.items[0]['id']"));
        ScenarioClient.checkExtract("s", new Extract("id", "json", "$.data.items[0].id"));
        for (var wrong : new Extract[] {new Extract("a", "regex", "id=(\\d+"),
                new Extract("b", "regex", "id=\\d+"), new Extract("c", "json", "$.items[*].id"),
                new Extract("d", "xpath", "//td")}) {
            var error = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> ScenarioClient.checkExtract("s", wrong));
            assertTrue(error.getMessage().contains(wrong.name()));
        }
    }
}
