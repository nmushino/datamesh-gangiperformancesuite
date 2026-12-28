package io.quarkusdroneshop.gangi;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Trino の HTTP API で、読み取りの問い合わせを1回行う。 */
final class TrinoClient {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http;
    private final Model.Trino config;

    TrinoClient(HttpClient http, Model.Trino config) {
        this.http = http;
        this.config = config;
    }

    /** 全部の行を返す。30秒で打ち切る。 */
    List<JsonNode> query(String sql) throws IOException, InterruptedException {
        var base = URI.create(config.url().replaceAll("/+$", ""));
        long until = System.nanoTime() + 30_000_000_000L;
        var response = send(builder(URI.create(base + "/v1/statement")).POST(HttpRequest.BodyPublishers.ofString(sql)));
        var rows = new ArrayList<JsonNode>();
        while (true) {
            if (response.has("error")) {
                throw new IOException(response.path("error").path("message").asString("問い合わせに失敗しました"));
            }
            response.path("data").forEach(rows::add);
            var next = response.path("nextUri").asString("");
            if (next.isEmpty()) {
                return rows;
            }
            if (System.nanoTime() > until) {
                throw new IOException("30秒以内に結果が返りませんでした");
            }
            // 認証の値を別のホストへ送らないよう、続きも登録した接続先へ問い合わせる
            var uri = URI.create(next);
            var query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            response = send(builder(URI.create(base.getScheme() + "://" + base.getRawAuthority() + uri.getRawPath()
                    + query)).GET());
        }
    }

    private HttpRequest.Builder builder(URI uri) {
        var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("X-Trino-User", config.user()).header("X-Trino-Time-Zone", "UTC");
        if (!config.authorization().isEmpty()) {
            builder.header("Authorization", Templates.apply(config.authorization(), Map.of()));
        }
        return builder;
    }

    private JsonNode send(HttpRequest.Builder request) throws IOException, InterruptedException {
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode());
        }
        return JSON.readTree(response.body());
    }
}
