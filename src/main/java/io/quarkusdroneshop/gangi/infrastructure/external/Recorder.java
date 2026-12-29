package io.quarkusdroneshop.gangi.infrastructure.external;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tools.jackson.databind.ObjectMapper;

/** 同じ Pod の記録用ブラウザ (recorder/) を操作する。 */
@ApplicationScoped
public class Recorder {
    private static final long TICKET_MILLIS = 60_000;

    @ConfigProperty(name = "gangi.recorder.url")
    String url;

    @Inject
    ObjectMapper mapper;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final Map<String, Long> tickets = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public static class Unavailable extends IllegalStateException {
        Unavailable() {
            super("記録用ブラウザに接続できません（recorder コンテナを確認してください）");
        }
    }

    public HttpResponse<byte[]> get(String path) {
        return send(HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(10))
                .header("X-Recorder", "1").GET().build());
    }

    public byte[] post(String path, Object body) {
        var request = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(90))
                .header("X-Recorder", "1")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
        var response = send(request);
        if (response.statusCode() != 200) {
            String message;
            try {
                message = mapper.readTree(response.body()).path("message").asString("記録用ブラウザでエラーが起きました");
            } catch (RuntimeException e) {
                message = "記録用ブラウザでエラーが起きました";
            }
            throw new IllegalStateException(message);
        }
        return response.body();
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new Unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable();
        }
    }

    /** 画面転送の接続に1回だけ使える。 */
    public String newTicket() {
        tickets.values().removeIf(expiry -> expiry < System.currentTimeMillis());
        var bytes = new byte[16];
        random.nextBytes(bytes);
        var ticket = HexFormat.of().formatHex(bytes);
        tickets.put(ticket, System.currentTimeMillis() + TICKET_MILLIS);
        return ticket;
    }

    public boolean useTicket(String ticket) {
        var expiry = ticket == null ? null : tickets.remove(ticket);
        return expiry != null && expiry >= System.currentTimeMillis();
    }
}
