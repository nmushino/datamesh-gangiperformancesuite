package io.quarkusdroneshop.gangi.infrastructure.external;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.dataproduct.Trino;
import io.quarkusdroneshop.gangi.domain.scenario.Templates;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Trino の HTTP API で、読み取りの問い合わせを1回行う。 */
public final class TrinoClient {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http;
    private final Trino config;

    private String token;
    private long expires;

    public TrinoClient(HttpClient http, Trino config) {
        this.http = http;
        this.config = config;
    }

    /** 全部の行を返す。30秒で打ち切る。 */
    public List<JsonNode> query(String sql) throws IOException, InterruptedException {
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

    private HttpRequest.Builder builder(URI uri) throws IOException, InterruptedException {
        var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("X-Trino-Time-Zone", "UTC");
        boolean authenticated = !config.tokenUrl().isEmpty() || !config.authorization().isEmpty();
        // 認証する場合は、指定が無ければトークンの利用者のまま問い合わせる (別の名前は、なりすましになる)
        if (!config.user().isEmpty() || !authenticated) {
            builder.header("X-Trino-User", config.user().isEmpty() ? "gangi" : config.user());
        }
        if (!config.tokenUrl().isEmpty()) {
            builder.header("Authorization", "Bearer " + token());
        } else if (!config.authorization().isEmpty()) {
            builder.header("Authorization", Templates.apply(config.authorization(), Map.of()));
        }
        return builder;
    }

    /** 期限の1分前に取り直す。 */
    private synchronized String token() throws IOException, InterruptedException {
        if (token != null && System.nanoTime() < expires) {
            return token;
        }
        var form = "grant_type=client_credentials&scope=openid&client_id=" + encode(config.clientId())
                + "&client_secret=" + encode(Templates.apply(config.clientSecret(), Map.of()));
        var response = http.send(HttpRequest.newBuilder(URI.create(config.tokenUrl()))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            // 応答の本文は、秘密が含まれることがあるので出さない
            throw new IOException("トークンを取得できません: HTTP " + response.statusCode());
        }
        var body = JSON.readTree(response.body());
        token = body.path("access_token").asString("");
        if (token.isEmpty()) {
            throw new IOException("トークンを取得できません");
        }
        expires = System.nanoTime() + Math.max(0, body.path("expires_in").asLong(300) - 60) * 1_000_000_000L;
        return token;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private JsonNode send(HttpRequest.Builder request) throws IOException, InterruptedException {
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode());
        }
        return JSON.readTree(response.body());
    }
}
