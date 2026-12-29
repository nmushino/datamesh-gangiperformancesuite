package io.quarkusdroneshop.gangi.infrastructure.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import io.quarkus.vertx.http.runtime.filters.Filters;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** パスワードを設定すると Basic 認証。更新系は画面からの呼び出しだけを受け付ける。 */
@ApplicationScoped
public class AccessFilter {
    @ConfigProperty(name = "gangi.password")
    Optional<String> password;

    void register(@Observes Filters filters) {
        filters.register(rc -> {
            var request = rc.request();
            var path = rc.normalizedPath();
            // 画面転送 (WebSocket) は、認証済みの API で発行した1回限りの切符で確かめる
            if (path.startsWith("/q/health") || path.equals(RecordScreen.PATH)) {
                rc.next();
                return;
            }
            if (password.filter(p -> !p.isBlank()).isPresent()) {
                var expected = "Basic " + Base64.getEncoder()
                        .encodeToString(("gangi:" + password.get()).getBytes(StandardCharsets.UTF_8));
                var actual = request.getHeader("Authorization");
                if (actual == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        actual.getBytes(StandardCharsets.UTF_8))) {
                    rc.response().setStatusCode(401).putHeader("WWW-Authenticate",
                            "Basic realm=\"Gangi Performance Suite\"")
                            .end();
                    return;
                }
            }
            // 他サイトのフォーム送信を防ぐ（独自ヘッダーはクロスサイトでは付けられない）
            var method = request.method().name();
            if (path.startsWith("/api/") && !method.equals("GET") && !method.equals("HEAD")
                    && request.getHeader("X-Gangi") == null) {
                rc.response().setStatusCode(403).end("X-Gangi header required");
                return;
            }
            rc.next();
        }, 100);
    }
}
