package io.quarkusdroneshop.gangi.infrastructure.http;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** 許可したホスト以外へは送らない。起動時の指定（固定）と、設定画面で登録した分を合わせる。 */
@ApplicationScoped
public class TargetGuard {
    private static final String KIND = "hosts";
    /** 1ラベルの名前、ドメイン名、IPv4。 */
    private static final Pattern NAME = Pattern.compile(
            "[a-z0-9]+(-+[a-z0-9]+)*(\\.[a-z0-9]+(-+[a-z0-9]+)*)*");

    @ConfigProperty(name = "gangi.allowed-hosts")
    public List<String> allowed;

    @Inject
    Store store;

    public record Host(String host, String note, String addedAt) {
    }

    public record Entry(String host, String note, String addedAt, boolean fixed) {
    }

    public List<Entry> entries() {
        var entries = new ArrayList<Entry>();
        // "-" は「固定のドメインは無し」の指定
        allowed.stream().map(a -> a.strip().toLowerCase(Locale.ROOT)).filter(a -> !a.isEmpty() && !a.equals("-"))
                .forEach(a -> entries.add(new Entry(a, "", null, true)));
        if (store != null) {
            store.list(KIND, Host.class).stream().sorted(Comparator.comparing(Host::host))
                    .filter(h -> entries.stream().noneMatch(e -> e.host().equals(h.host())))
                    .forEach(h -> entries.add(new Entry(h.host(), h.note(), h.addedAt(), false)));
        }
        return entries;
    }

    /** URL を貼り付けても、ホスト名だけを登録する。 */
    public Host add(String input, String note, boolean consent) {
        var host = hostOf(input);
        if (entries().stream().anyMatch(e -> e.host().equals(host))) {
            throw new IllegalArgumentException(host + " は登録済みなので、登録は要りません（ポート番号が違っても使えます）");
        }
        if (!consent) {
            throw new IllegalArgumentException("「対象は自分が管理している、または許可を得た環境です」にチェックを入れてから、登録してください");
        }
        var value = new Host(host, note == null ? "" : note.strip(), Instant.now().toString());
        store.put(KIND, id(host), value);
        return value;
    }

    public void remove(String input) {
        var host = hostOf(input);
        if (allowed.stream().anyMatch(a -> a.strip().equalsIgnoreCase(host))) {
            throw new IllegalArgumentException("起動時の指定（GANGI_ALLOWED_HOSTS）の分は、画面から削除できません");
        }
        store.delete(KIND, id(host));
    }

    public static String hostOf(String input) {
        var text = input == null ? "" : input.strip().toLowerCase(Locale.ROOT);
        // http://、ポート番号、パスが付いていても、ホスト名だけを使う
        text = text.replaceFirst("^https?://", "").replaceFirst("[/?#].*$", "").replaceFirst(":[0-9]{1,5}$", "");
        boolean wildcard = text.startsWith("*.");
        var name = wildcard ? text.substring(2) : text;
        // *.com のような広すぎる指定は受け付けない
        if (name.length() > 253 || !NAME.matcher(name).matches() || wildcard && !name.contains(".")) {
            throw new IllegalArgumentException("ホスト名か URL を入れてください（例: shop.example.com、*.apps.example.com）");
        }
        return text;
    }

    private static String id(String host) {
        return UUID.nameUUIDFromBytes(host.getBytes(StandardCharsets.UTF_8)).toString();
    }

    public URI checkBase(String baseUrl) {
        return checkBase(baseUrl, List.of());
    }

    /** http(s)://ホスト の形かだけを確かめる。登録したドメインには限らない（AI評価の接続先で使う）。 */
    public static URI checkUrl(String baseUrl) {
        URI uri;
        try {
            uri = URI.create(baseUrl == null ? "" : baseUrl.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("対象URLが正しくありません");
        }
        var scheme = uri.getScheme();
        if (uri.getHost() == null || uri.getUserInfo() != null
                || !("http".equals(scheme) || "https".equals(scheme))) {
            throw new IllegalArgumentException("対象URLは http(s)://ホスト の形で指定してください");
        }
        return uri;
    }

    /** extra は、これから登録するドメイン。 */
    public URI checkBase(String baseUrl, List<String> extra) {
        var uri = checkUrl(baseUrl);
        var host = uri.getHost().toLowerCase(Locale.ROOT);
        boolean ok = java.util.stream.Stream.concat(allowed().stream(), extra.stream())
                .anyMatch(a -> a.startsWith("*.") ? host.endsWith(a.substring(1)) : host.equals(a));
        if (!ok) {
            throw new IllegalArgumentException(
                    "許可されていないホストです: " + host + "（先に「ドメイン登録」で登録してください）");
        }
        return uri;
    }

    public List<String> allowed() {
        return entries().stream().map(Entry::host).toList();
    }

    /** base にパスをつなぐ。差し込み後のパスで別ホストへ向くものは拒否する。 */
    /** 登録したドメインの URL か。 */
    public boolean permits(String url) {
        try {
            checkBase(url);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** パスに URL を書いたステップは、登録したドメインに限る。ホストに差し込みは使えない。 */
    public void checkStepHosts(List<Step> steps) {
        for (var step : steps) {
            if (step.path() != null && step.path().matches("(?i)https?://.*")) {
                checkLookup(step.path(), step.name());
            }
        }
    }

    /** 到達確認の URL を検査する。パスはそのまま、URL は登録したドメインに限り、ホストに差し込みは使えない。 */
    public void checkArrivals(List<Step> steps) {
        for (var step : steps) {
            var a = step.arrival();
            if (a == null) {
                continue;
            }
            if (a.timeoutSeconds() < 1 || a.timeoutSeconds() > 120 || a.sloSeconds() <= 0
                    || a.maxLostPercent() < 0 || a.maxLostPercent() > 100) {
                throw new IllegalArgumentException("到達確認の基準を確認してください（待つ時間は1〜120秒）: " + step.name());
            }
            checkLookup(a.url(), step.name());
            if (a.hops().size() > 5) {
                throw new IllegalArgumentException("途中の地点は5つまでです: " + step.name());
            }
            for (var hop : a.hops()) {
                if (hop.name() == null || hop.name().isBlank() || hop.url() == null || hop.url().isBlank()) {
                    throw new IllegalArgumentException("途中の地点は「名前 URL 文字」で指定してください: " + step.name());
                }
                checkLookup(hop.url(), step.name());
            }
            if (!a.schemaUrl().isEmpty()) {
                checkLookup(a.schemaUrl(), step.name());
            }
        }
    }

    /** パスはそのまま、URL は登録したドメインに限る。 */
    void checkLookup(String url, String where) {
        if (url.startsWith("/")) {
            return;
        }
        var authority = url.replaceFirst("^[a-zA-Z]+://", "").split("[/?#]", 2)[0];
        if (authority.contains("$")) {
            throw new IllegalArgumentException("URL のホストには、差し込みを使えません: " + where);
        }
        checkBase(url.replaceAll("\\$\\{[^}]*}", "x"));
    }

    public static URI resolve(URI base, String path) {
        if (path == null || !path.startsWith("/")) {
            throw new IllegalStateException("パスは / で始めてください: " + path);
        }
        var prefix = base.toString().replaceAll("/+$", "");
        var uri = URI.create(prefix + path.replace(" ", "%20"));
        if (!base.getHost().equalsIgnoreCase(uri.getHost()) || base.getPort() != uri.getPort()) {
            throw new IllegalStateException("対象外のホストへは送れません: " + path);
        }
        return uri;
    }
}
