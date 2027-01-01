package io.quarkusdroneshop.gangi.infrastructure.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ResponseBodiesTest {

    private static final String PING = "event:ping\ndata:ping\n\n";
    private static HttpServer server;

    @BeforeAll
    static void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        // ping を送り続けて、自分からは閉じない
        server.createContext("/stream", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) {
                while (!Thread.currentThread().isInterrupted()) {
                    out.write(PING.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(100);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    private static String get(boolean needBody) {
        return assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/stream");
            try (var http = HttpClient.newHttpClient()) {
                return http.send(HttpRequest.newBuilder(uri).build(), ResponseBodies.text(needBody)).body();
            }
        });
    }

    @Test
    void doesNotWaitForTheEndOfAnEventStream() {
        assertEquals("", get(false));
    }

    @Test
    void readsTheFirstEventWhenTheBodyIsChecked() {
        assertEquals(PING, get(true));
    }
}
