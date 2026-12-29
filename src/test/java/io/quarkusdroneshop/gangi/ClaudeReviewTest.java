package io.quarkusdroneshop.gangi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import com.sun.net.httpserver.HttpServer;
import io.quarkusdroneshop.gangi.infrastructure.external.AiReview;
import org.junit.jupiter.api.Test;

class ClaudeReviewTest {
    @Test
    void sendsTheReportToTheMessagesApi() throws IOException, InterruptedException {
        var seen = new ArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            seen.add(path + " " + exchange.getRequestHeaders().getFirst("authorization") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var body = path.endsWith("/models")
                    ? "{\"data\":[{\"id\":\"claude-opus-5-6\",\"type\":\"model\",\"display_name\":\"o\",\"created_at\":\"2026-01-01T00:00:00Z\"}],\"has_more\":false,\"first_id\":null,\"last_id\":null}"
                    : "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-opus-5-6\",\"stop_reason\":\"end_turn\",\"stop_sequence\":null,"
                            + "\"content\":[{\"type\":\"text\",\"text\":\"{\\\"evaluation\\\":\\\"ok\\\",\\\"issues\\\":[],\\\"actions\\\":[]}\"}],\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}";
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var config = new AiReview.Config("http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                    "claude-opus-5-6", "${secret.trino_test}", "claude");
            assertEquals(List.of("claude-opus-5-6"), AiReview.models(null, config));
            assertEquals("ok", AiReview.ask(null, config, "{\"passed\":true}").evaluation());
            var sent = seen.get(1);
            assertTrue(sent.startsWith("/v1/messages Bearer dummy-value "), sent);
            assertTrue(sent.contains("\"fallbacks\":\"default\""), sent);
            assertFalse(sent.contains("temperature"), sent);
        } finally {
            server.stop(0);
        }
    }
}
