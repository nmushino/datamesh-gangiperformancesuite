package io.quarkusdroneshop.gangi.infrastructure.monitoring;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.databind.ObjectMapper;

/** 画面から登録した別クラスタの接続情報。トークンは保存するだけで、画面には返さない。 */
@ApplicationScoped
public class ClusterRegistry {
    private static final String KIND = "clusters";

    @Inject
    Store store;

    @Inject
    ObjectMapper mapper;

    public record Stored(String name, String url, String token, String ca) {
    }

    /** 画面に返す内容。expiresAt はトークンから読めた場合だけ。 */
    public record Info(String name, String url, boolean hasCa, String expiresAt) {
    }

    public List<Stored> all() {
        return store.list(KIND, Stored.class);
    }

    public Stored find(String name) {
        return all().stream().filter(c -> c.name().equals(name)).findFirst().orElse(null);
    }

    public List<Info> infos() {
        return all().stream()
                .map(c -> new Info(c.name(), c.url(), c.ca() != null && !c.ca().isBlank(), expiry(c.token())))
                .toList();
    }

    /** 同じ名前は上書き。トークンが空なら、接続先が変わらない場合に限り前のものを使う。 */
    public void save(String name, String url, String token, String ca) {
        var stored = prepare(name, url, token, ca);
        store.put(KIND, stored.name(), stored);
    }

    /** 保存する内容を確かめて組み立てる。保存はしない。 */
    public Stored prepare(String name, String url, String token, String ca) {
        if (name == null || !name.matches("[A-Za-z0-9\\-]{1,30}")) {
            throw new IllegalArgumentException("クラスタ名は英数字と - で30文字までです");
        }
        var checkedUrl = checkUrl(url);
        var previous = find(name);
        var secret = token == null ? "" : token.strip();
        if (secret.isEmpty()) {
            if (previous == null || !previous.url().equals(checkedUrl)) {
                // 保存済みのトークンを、別の接続先へ送らせない
                throw new IllegalArgumentException("新規登録とURLの変更では、トークンを入力してください");
            }
            secret = previous.token();
        } else if (!secret.matches("[A-Za-z0-9._~+/=\\-]+")) {
            throw new IllegalArgumentException("トークンに使えない文字があります（改行や空白を確認してください）");
        }
        var pem = ca == null ? "" : ca.strip();
        if (pem.isEmpty() && previous != null && previous.url().equals(checkedUrl)) {
            pem = previous.ca();
        }
        if (!pem.isEmpty()) {
            checkPem(pem);
        }
        return new Stored(name, checkedUrl, secret, pem);
    }

    public void delete(String name) {
        store.delete(KIND, name);
    }

    private static String checkUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.strip().replaceAll("/+$", ""));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("API の URL が正しくありません");
        }
        boolean local = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost()); // NOPMD 手元の接続かの判定
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || (uri.getPath() != null && !uri.getPath().isEmpty())
                || !("https".equals(uri.getScheme()) || (local && "http".equals(uri.getScheme())))) {
            throw new IllegalArgumentException("API の URL は https://ホスト:ポート の形で入力してください");
        }
        return uri.toString();
    }

    private static void checkPem(String pem) {
        try {
            var certs = CertificateFactory.getInstance("X.509")
                    .generateCertificates(new ByteArrayInputStream(pem.getBytes(StandardCharsets.UTF_8)));
            if (certs.isEmpty()) {
                throw new IllegalArgumentException("CA証明書を読めません");
            }
        } catch (java.security.cert.CertificateException e) {
            throw new IllegalArgumentException("CA証明書を読めません（-----BEGIN CERTIFICATE----- から貼ってください）");
        }
    }

    private String expiry(String token) {
        try {
            var payload = Base64.getUrlDecoder().decode(token.split("\\.")[1]);
            long exp = mapper.readTree(new String(payload, StandardCharsets.UTF_8)).path("exp").asLong(0);
            return exp == 0 ? null : Instant.ofEpochSecond(exp).toString();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
