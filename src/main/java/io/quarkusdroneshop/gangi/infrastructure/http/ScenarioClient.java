package io.quarkusdroneshop.gangi.infrastructure.http;

import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import io.quarkusdroneshop.gangi.domain.scenario.Arrival;
import io.quarkusdroneshop.gangi.domain.scenario.Extract;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.domain.scenario.Templates;
import tools.jackson.databind.ObjectMapper;

/** 1人分のシナリオを軽いHTTPクライアントで再生する。 */
public final class ScenarioClient {
    private static final Set<String> SKIP_HEADERS = Set.of("host", "connection", "content-length", "expect",
            "upgrade", "cookie");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** status は応答が無ければ 0。 */
    public record Result(boolean ok, long nanos, String error, int status, boolean page, long sentBytes,
            long receivedBytes) {
    }

    /** UTF-8 にしたときのバイト数。 */
    private static long bytes(String text) {
        if (text == null) {
            return 0;
        }
        long n = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // サロゲートは2文字で4バイト
            n += c < 0x80 ? 1 : c < 0x800 || Character.isSurrogate(c) ? 2 : 3;
        }
        return n;
    }

    private static final Pattern WHOLE = Pattern.compile("\\$\\{([^}]+)}");

    private final HttpClient http;
    private final URI base;
    private final Map<String, String> vars;
    /** 最初に渡された値（CSV の列など）。同じ名前の取り出しより優先する。 */
    private final Set<String> given;
    /** Cookie はホストごとに持つ。ログイン先（Keycloak など）の分を、対象に送らない。 */
    private final Map<String, Map<String, String>> cookies = new LinkedHashMap<>();
    /** 対象のほかに送ってよい URL（登録したドメイン）。 */
    private Predicate<String> registered = url -> false;

    /** プレビュー用に、直前に送った内容と受けた内容を残す。負荷試験では使わない。 */
    public record Exchange(String url, Map<String, String> headers, String body, String response, boolean html) {
    }

    public boolean capture;
    public Exchange last;

    public ScenarioClient(HttpClient http, URI base, Map<String, String> vars) {
        this.http = http;
        this.base = base;
        this.vars = new LinkedHashMap<>(vars);
        this.given = Set.copyOf(vars.keySet());
    }

    public ScenarioClient allow(Predicate<String> registered) {
        this.registered = registered;
        return this;
    }

    private static String origin(String url) {
        return url.replaceFirst("^([a-zA-Z]+://[^/?#]*).*$", "$1").toLowerCase(Locale.ROOT);
    }

    /** ステップの宛先。/ で始まるパスは対象、URL は対象か登録したドメインに限る。 */
    private URI destination(String path) {
        var whole = path == null ? null : WHOLE.matcher(path);
        var value = whole != null && whole.matches() ? vars.get(whole.group(1)) : null;
        // パス全体が取り出した URL（ログイン画面の送信先や Location）のときは、そのまま使う
        var url = value != null && value.matches("(?i)(https?://|/).*") ? value.replace("&amp;", "&")
                : path == null ? null : Templates.apply(path, urlVars());
        if (url == null || !url.matches("(?i)https?://.*")) {
            return TargetGuard.resolve(base, url);
        }
        var origin = origin(url);
        if (!origin.equals(origin(base.toString())) && !registered.test(origin)) {
            throw new IllegalStateException("許可されていないホストへは送れません（「ドメイン登録」で登録してください）: " + origin);
        }
        return URI.create(url.replace(" ", "%20"));
    }

    private String cookieHeader(URI uri) {
        return cookies.getOrDefault(uri.getHost().toLowerCase(Locale.ROOT), Map.of()).entrySet().stream()
                .map(c -> c.getKey() + "=" + c.getValue()).collect(Collectors.joining("; "));
    }

    public static HttpClient newHttpClient() {
        // リダイレクトは追わない（記録した通信を1件ずつ再生する）
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public Result execute(Step step) throws InterruptedException {
        long started = 0;
        try {
            var builder = HttpRequest.newBuilder(destination(step.path()))
                    .timeout(Duration.ofSeconds(30));
            var body = Templates.apply(step.body(), bodyVars(step));
            builder.method(step.method(), body == null || body.isEmpty() ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
            if (step.headers() != null) {
                for (var h : step.headers().entrySet()) {
                    if (!SKIP_HEADERS.contains(h.getKey().toLowerCase())) {
                        builder.header(h.getKey(), Templates.apply(h.getValue(), vars));
                    }
                }
            }
            var cookie = cookieHeader(builder.copy().build().uri());
            if (!cookie.isEmpty()) {
                builder.header("Cookie", cookie);
            }
            var request = builder.build();
            if (capture) {
                last = new Exchange(request.uri().toString(), flatten(request.headers().map()), body, null, false);
            }
            started = System.nanoTime();
            var needBody = step.expectText() != null && !step.expectText().isEmpty()
                    || step.extracts() != null && !step.extracts().isEmpty();
            var response = http.send(request, ResponseBodies.text(needBody));
            long nanos = System.nanoTime() - started;
            if (capture) {
                last = new Exchange(last.url(), last.headers(), last.body(), response.body(),
                        response.headers().firstValue("content-type").orElse("").contains("html"));
            }
            storeCookies(response);
            var error = verify(step, response);
            if (error == null) {
                error = extract(step, response);
            }
            // ページビュー: 成功した応答のうち、画面の HTML
            boolean page = response.statusCode() / 100 == 2
                    && response.headers().firstValue("content-type").orElse("").contains("text/html");
            return new Result(error == null, nanos, error, response.statusCode(), page, bytes(body),
                    bytes(response.body()));
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            long nanos = started == 0 ? 0 : System.nanoTime() - started;
            var message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new Result(false, nanos, message, 0, false, 0, 0);
        }
    }

    /** 今の値。無ければ null。 */
    public String var(String name) {
        return vars.get(name);
    }

    /** 到達確認の問い合わせを、今の値を差し込んで作る。 */
    public ArrivalTracker.Check arrivalCheck(Arrival a, long sent) {
        var probes = new java.util.ArrayList<ArrivalTracker.Probe>();
        for (var hop : a.hops()) {
            probes.add(new ArrivalTracker.Probe(hop.name(), lookup(hop.url(), a.headers()),
                    Templates.apply(hop.expectText() == null ? "" : hop.expectText(), vars)));
        }
        probes.add(new ArrivalTracker.Probe("到着先", lookup(a.url(), a.headers()),
                Templates.apply(a.expectText(), vars)));
        return new ArrivalTracker.Check(probes, sent, a.timeoutSeconds(),
                a.schemaUrl().isEmpty() ? null : lookup(a.schemaUrl(), a.headers()), a.schemaRoot());
    }

    private HttpRequest lookup(String template, Map<String, String> headers) {
        var uri = arrivalUri(base, template, Templates.apply(template, urlVars()));
        var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET();
        headers.forEach((k, v) -> {
            if (!SKIP_HEADERS.contains(k.toLowerCase())) {
                builder.header(k, Templates.apply(v, vars));
            }
        });
        // Cookie は、シナリオの対象と同じ相手にだけ送る
        var cookie = cookieHeader(uri);
        if (!cookie.isEmpty() && base.getAuthority().equalsIgnoreCase(uri.getAuthority())) {
            builder.header("Cookie", cookie);
        }
        return builder.build();
    }

    /** 差し込んだ値で、接続先が書いた URL と変わらないようにする。 */
    private static URI arrivalUri(URI base, String template, String url) {
        if (template.startsWith("/")) {
            return TargetGuard.resolve(base, url);
        }
        var uri = URI.create(url.replace(" ", "%20"));
        var written = URI.create(template.replaceAll("\\$\\{[^}]*}", "x"));
        if (uri.getHost() == null || !written.getAuthority().equalsIgnoreCase(uri.getAuthority())) {
            throw new IllegalStateException("到達確認の接続先が変わっています: " + template);
        }
        return uri;
    }

    private static Map<String, String> flatten(Map<String, List<String>> headers) {
        var out = new LinkedHashMap<String, String>();
        headers.forEach((k, v) -> out.put(k, String.join(", ", v)));
        return out;
    }

    private Map<String, String> urlVars() {
        var encoded = new LinkedHashMap<String, String>();
        vars.forEach((k, v) -> encoded.put(k, URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return encoded;
    }

    private Map<String, String> bodyVars(Step step) {
        var type = step.headers() == null ? "" : step.headers().entrySet().stream()
                .filter(h -> h.getKey().equalsIgnoreCase("content-type")).map(Map.Entry::getValue)
                .findFirst().orElse("");
        return type.contains("x-www-form-urlencoded") ? urlVars() : vars;
    }

    private void storeCookies(HttpResponse<String> response) {
        var jar = cookies.computeIfAbsent(response.uri().getHost().toLowerCase(Locale.ROOT),
                h -> new LinkedHashMap<>());
        for (var header : response.headers().allValues("set-cookie")) {
            try {
                for (var c : HttpCookie.parse(header)) {
                    if (c.getMaxAge() == 0 || c.getValue().isEmpty()) {
                        jar.remove(c.getName());
                        vars.remove("cookie." + c.getName());
                    } else {
                        jar.put(c.getName(), c.getValue());
                        vars.put("cookie." + c.getName(), c.getValue());
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // 解釈できない Cookie は使わない
            }
        }
    }

    private static String verify(Step step, HttpResponse<String> response) {
        int status = response.statusCode();
        var expect = step.expectStatus();
        boolean statusOk = expect == null || expect.isBlank() ? status < 400
                : java.util.Arrays.stream(expect.split(",")).anyMatch(s -> s.strip().equals(String.valueOf(status)));
        if (!statusOk) {
            return "HTTP " + status + (expect == null || expect.isBlank() ? "" : "（期待は " + expect + "）");
        }
        if (step.expectText() != null && !step.expectText().isEmpty()
                && !response.body().contains(step.expectText())) {
            return "応答に「" + step.expectText() + "」がありません";
        }
        return null;
    }

    /** JSONPath の $.a.b[0] や ['a'] の書き方を、点区切り a.b.0 にする。 */
    public static String dotted(String expr) {
        return expr.strip().replaceFirst("^\\$", "").replaceAll("\\[\\s*['\"]([^'\"\\]]+)['\"]\\s*]", ".$1")
                .replaceAll("\\[\\s*(\\d+)\\s*]", ".$1").replaceFirst("^\\.", "");
    }

    /** 取り出しの指定の誤りは、保存するときに知らせる。 */
    public static void checkExtract(String step, Extract e) {
        var where = step + " の取り出し「" + e.name() + "」: ";
        var type = e.type() == null ? "regex" : e.type();
        if (e.expr() == null || e.expr().isBlank()) {
            throw new IllegalArgumentException(where + "式を入れてください");
        }
        if (type.equals("regex")) {
            int groups;
            try {
                groups = Pattern.compile(e.expr()).matcher("").groupCount();
            } catch (java.util.regex.PatternSyntaxException ex) {
                throw new IllegalArgumentException(where + "正規表現の書き方に誤りがあります（" + (ex.getIndex() + 1) + "文字目付近）");
            }
            if (groups == 0) {
                throw new IllegalArgumentException(where + "取り出す部分を ( ) で囲んでください");
            }
        } else if (type.equals("json")) {
            var path = dotted(e.expr());
            if (path.isEmpty() || path.startsWith("/") || path.matches(".*(\\[|]|\\*|\\?|\\.\\.|\\.$).*")) {
                throw new IllegalArgumentException(where
                        + "JSON は data.items.0.id か $.data.items[0].id の形で指定してください（* や条件は使えません）");
            }
        } else if (type.equals("header")) {
            // 「ヘッダー名 正規表現」なら、値の一部を取り出す
            var parts = e.expr().strip().split("\\s+", 2);
            if (parts.length == 2) {
                try {
                    if (Pattern.compile(parts[1]).matcher("").groupCount() == 0) {
                        throw new IllegalArgumentException(where + "取り出す部分を ( ) で囲んでください");
                    }
                } catch (java.util.regex.PatternSyntaxException ex) {
                    throw new IllegalArgumentException(where + "正規表現の書き方に誤りがあります（" + (ex.getIndex() + 1) + "文字目付近）");
                }
            }
        } else {
            throw new IllegalArgumentException(where + "種類は regex、json、header のどれかです（XPath は使えません）");
        }
    }

    /** ヘッダーの値。pattern があれば、その ( ) の部分。 */
    public static String headerPart(String value, String pattern) {
        if (value == null || pattern == null) {
            return value;
        }
        var m = Pattern.compile(pattern).matcher(value);
        return m.find() && m.groupCount() > 0 ? m.group(1) : null;
    }

    private String extract(Step step, HttpResponse<String> response) {
        if (step.extracts() == null) {
            return null;
        }
        for (var e : step.extracts()) {
            if (given.contains(e.name())) {
                continue;
            }
            String value = null;
            switch (e.type() == null ? "regex" : e.type()) {
                case "header" -> {
                    var parts = e.expr().strip().split("\\s+", 2);
                    value = headerPart(response.headers().firstValue(parts[0]).orElse(null),
                            parts.length == 2 ? parts[1] : null);
                }
                case "json" -> {
                    try {
                        var node = JSON.readTree(response.body());
                        for (var part : dotted(e.expr()).split("\\.")) {
                            node = node == null ? null
                                    : node.isArray() ? node.get(Integer.parseInt(part)) : node.get(part);
                        }
                        value = node == null || node.isNull() ? null : node.asString(null);
                    } catch (RuntimeException ex) {
                        value = null;
                    }
                }
                default -> {
                    var m = Pattern.compile(e.expr()).matcher(response.body());
                    value = m.find() && m.groupCount() > 0 ? m.group(1) : null;
                }
            }
            if (value == null) {
                return "値を取り出せません: " + e.name();
            }
            vars.put(e.name(), value);
        }
        return null;
    }
}
