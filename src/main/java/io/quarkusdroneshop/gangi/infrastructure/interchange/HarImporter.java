package io.quarkusdroneshop.gangi.infrastructure.interchange;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import io.quarkusdroneshop.gangi.domain.scenario.Correlator;
import io.quarkusdroneshop.gangi.domain.scenario.Extract;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import tools.jackson.databind.JsonNode;

/** Playwright などが書き出す HAR を、軽いHTTPシナリオにする。 */
public final class HarImporter {
    private static final Pattern STATIC_PATH = Pattern.compile(
            "(?i).*\\.(css|js|mjs|map|png|jpe?g|gif|svg|webp|ico|woff2?|ttf|otf|mp4|webm)$");
    private static final Pattern CSRF = Pattern.compile("(?i).*(csrf|xsrf|^_token$|authenticity_token).*");
    private static final Pattern SECRET = Pattern.compile("(?i).*(passw|pwd|secret|token|api[_-]?key).*");
    /** ブラウザが自分で付けるヘッダー。これ以外（独自のヘッダー）はシナリオに残す。 */
    private static final Pattern BROWSER_HEADER = Pattern.compile("(:.*|sec-.*|if-.*|proxy-.*|accept-encoding"
            + "|accept-language|cache-control|connection|content-length|cookie|dnt|expect|host|keep-alive|origin"
            + "|pragma|priority|purpose|referer|te|trailer|transfer-encoding|upgrade|upgrade-insecure-requests"
            + "|user-agent|via)");
    private static final Pattern PASSWORD = Pattern.compile("(?i).*(passw|pwd).*");
    private static final Pattern INPUT_TAG = Pattern.compile("(?i)<input\\b[^>]*>");
    private static final Pattern HEADING = Pattern.compile("(?i)<h1\\b[^>]*>([^<&]{2,80})</h1>");
    private static final Pattern JSON_FIELD = Pattern.compile("\"([^\"\\\\]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    public record Imported(String baseUrl, List<Step> steps, int skipped, List<String> warnings,
            List<Correlator.Candidate> candidates, List<String> passwords) {
    }

    private HarImporter() {
    }

    public static Imported parse(JsonNode har, boolean skipStatic, boolean mask, boolean detectCsrf) {
        return parse(har, skipStatic, mask, detectCsrf, url -> false);
    }

    /** registered は、最初のホストのほかに取り込んでよい URL（登録したドメイン）。 */
    public static Imported parse(JsonNode har, boolean skipStatic, boolean mask, boolean detectCsrf,
            Predicate<String> registered) {
        var entries = har.path("log").path("entries");
        if (!entries.isArray() || entries.isEmpty()) {
            throw new IllegalArgumentException("HAR に通信がありません");
        }
        var steps = new ArrayList<Step>();
        var responses = new ArrayList<String>();
        var locations = new ArrayList<String>();
        var urls = new ArrayList<URI>();
        var warnings = new ArrayList<String>();
        String origin = null;
        int skipped = 0;
        long previousEnd = 0;
        String basic = null;
        for (var entry : entries) {
            var request = entry.path("request");
            var response = entry.path("response");
            var uri = uri(request.path("url").asString(""));
            var method = request.path("method").asText("GET");
            var mime = response.path("content").path("mimeType").asText("").toLowerCase(Locale.ROOT);
            if (request.path("url").asString("").matches("(?i)wss?://.*") || response.path("status").asInt(0) == 101) {
                warnings.add("WebSocket の通信は取り込めません。シナリオには含まれません");
                skipped++;
                continue;
            }
            if (uri == null || method.equals("OPTIONS") || (skipStatic && isStatic(uri, mime))) {
                skipped++;
                continue;
            }
            var thisOrigin = uri.getScheme() + "://" + uri.getRawAuthority();
            // ベーシック認証の問い合わせ（401）は再生しない。ブラウザが送った認証は記録に残らないため、後で足す
            if (response.path("status").asInt(0) == 401 && asksBasic(response)) {
                basic = thisOrigin;
                skipped++;
                continue;
            }
            if (origin == null) {
                origin = thisOrigin;
            }
            boolean other = !origin.equals(thisOrigin);
            if (other && !registered.test(thisOrigin)) {
                warnings.add("別のホストへの通信は含まれません（「ドメイン登録」に登録すると取り込みます）: " + thisOrigin);
                skipped++;
                continue;
            }
            var path = (uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            var headers = new LinkedHashMap<String, String>();
            for (var h : request.path("headers")) {
                var name = h.path("name").asString("");
                var lower = name.toLowerCase(Locale.ROOT);
                if (!lower.isEmpty() && !BROWSER_HEADER.matcher(lower).matches()) {
                    headers.put(name, h.path("value").asString(""));
                }
            }
            var body = request.path("postData").path("text").asString(null);
            if ((body == null || body.isEmpty()) && headers.entrySet().stream().anyMatch(h ->
                    h.getKey().equalsIgnoreCase("content-type") && h.getValue().startsWith("multipart/"))) {
                warnings.add(method + " " + uri.getPath() + ": ファイルのアップロードは、送る中身を記録できません。空で送ります");
            }
            long started = millis(entry.path("startedDateTime").asString(""));
            long gap = previousEnd == 0 || started == 0 ? 1000 : Math.min(10_000, Math.max(0, started - previousEnd));
            previousEnd = started == 0 ? 0 : started + (long) entry.path("time").asDouble(0);
            if (!steps.isEmpty()) {
                var last = steps.remove(steps.size() - 1);
                steps.add(new Step(last.name(), last.method(), last.path(), last.headers(), last.body(),
                        last.expectStatus(), last.expectText(), last.extracts(), (int) (gap / 2),
                        (int) (gap * 3 / 2)));
            }
            int status = response.path("status").asInt(0);
            urls.add(URI.create(thisOrigin + path));
            // 処理待ちの確認（404 や 202 の後、同じ GET が成功）は、成功した1回だけにする。再生では待たずに1回で判定する
            while (method.equals("GET") && status / 100 == 2 && !steps.isEmpty()) {
                int last = steps.size() - 1;
                if (!steps.get(last).method().equals("GET") || !urls.get(last).equals(urls.get(last + 1))
                        || !steps.get(last).expectStatus().matches("404|202")) {
                    break;
                }
                steps.remove(last);
                urls.remove(last);
                responses.remove(last);
                locations.remove(last);
                var notice = "処理を待って繰り返した確認は、成功した1回にまとめました。処理に時間がかかる場合は、「データ到達の確認」を使ってください";
                if (!warnings.contains(notice)) {
                    warnings.add(notice);
                }
            }
            steps.add(new Step((steps.size() + 1) + " " + method + " " + uri.getPath(), method,
                    other ? thisOrigin + path : path, headers,
                    body, status <= 0 || status == 304 ? "200" : String.valueOf(status),
                    // 別のホスト（ログイン画面など）の見出しは、言語で変わるので確かめない
                    other ? "" : heading(status, mime, content(response.path("content"))), new ArrayList<>(),
                    500, 1500));
            responses.add(content(response.path("content")));
            String location = null;
            for (var h : response.path("headers")) {
                if (h.path("name").asString("").equalsIgnoreCase("location")) {
                    location = h.path("value").asString("");
                }
            }
            locations.add(location);
        }
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("取り込める通信がありません（画像などを除くと0件です）");
        }
        if (detectCsrf) {
            linkRedirects(steps, urls, locations);
            linkActions(steps, urls, responses);
            linkTokens(steps, responses);
            linkCsrf(steps, responses, warnings);
            linkHidden(steps, responses);
        }
        // 本文のパスワードは、画面で入れられるように CSV の列にする
        var passwords = new LinkedHashSet<String>();
        if (mask) {
            steps.replaceAll(s -> mask(s, warnings, passwords));
        }
        if (basic != null && basic.equals(origin) && steps.stream().noneMatch(s -> s.headers().keySet().stream()
                .anyMatch(k -> k.equalsIgnoreCase("authorization")))) {
            steps.replaceAll(s -> {
                var headers = new LinkedHashMap<>(s.headers());
                headers.put("Authorization", "${secret.authorization}");
                return with(s, headers, s.body(), s.path());
            });
            warnings.add("ベーシック認証があります。環境変数 GANGI_SECRET_AUTHORIZATION に「Basic 」と「ユーザー名:パスワード」の Base64 を続けた値を設定してください");
        }
        if (steps.stream().anyMatch(s -> !s.expectText().isEmpty())) {
            warnings.add("画面の見出しを「応答に含む文字」に入れました。利用者ごとに変わる見出しは、編集で直してください");
        }
        var seen = new ArrayList<Correlator.Response>();
        for (int i = 0; i < responses.size(); i++) {
            seen.add(new Correlator.Response(responses.get(i), locations.get(i)));
        }
        return new Imported(origin, steps, skipped, warnings.stream().distinct().toList(),
                Correlator.find(steps, seen), List.copyOf(passwords));
    }

    /** 前の応答の Location に飛んだステップは、毎回その Location を使う（認可コードなどは1回しか使えない）。 */
    private static void linkRedirects(List<Step> steps, List<URI> urls, List<String> locations) {
        int count = 0;
        for (int i = 1; i < steps.size(); i++) {
            var url = urls.get(i);
            for (int j = i - 1; j >= 0 && steps.get(i).method().equals("GET"); j--) {
                var location = uri(locations.get(j) == null ? "" : locations.get(j));
                boolean relative = locations.get(j) != null && locations.get(j).startsWith("/");
                if (relative) {
                    location = urls.get(j).resolve(locations.get(j).replace(" ", "%20"));
                }
                if (location == null || !location.toString().equals(url.toString())) {
                    continue;
                }
                boolean sameAsTarget = url.getRawAuthority().equals(urls.get(0).getRawAuthority());
                // 変わらない行き先（同じホストの固定のパス）はそのまま。相対の Location は対象のホストの分だけ使う
                if (sameAsTarget && url.getRawQuery() == null
                        || relative && !urls.get(j).getRawAuthority().equals(urls.get(0).getRawAuthority())) {
                    break;
                }
                var name = "redirect" + (++count == 1 ? "" : count);
                steps.get(j).extracts().add(new Extract(name, "header", "location"));
                steps.set(i, with(steps.get(i), steps.get(i).headers(), steps.get(i).body(), "${" + name + "}"));
                break; // NOPMD 最初の1件だけを扱う
            }
        }
    }

    /** 毎回変わる送信先（ログイン画面のフォームなど）は、前の画面の action から取り出す。 */
    private static void linkActions(List<Step> steps, List<URI> urls, List<String> responses) {
        int count = 0;
        for (int i = 1; i < steps.size(); i++) {
            var url = urls.get(i);
            if (!steps.get(i).method().equals("POST") || url.getRawQuery() == null) {
                continue;
            }
            var full = url.toString().substring(0, url.toString().indexOf('?'));
            for (int j = i - 1; j >= 0; j--) {
                var html = responses.get(j).replace("&amp;", "&");
                var written = html.contains("action=\"" + url + "\"") ? full
                        : html.contains("action=\"" + url.getRawPath() + "?" + url.getRawQuery() + "\"")
                                ? url.getRawPath()
                                : null;
                if (written == null) {
                    continue;
                }
                var name = "action" + (++count == 1 ? "" : count);
                steps.get(j).extracts().add(new Extract(name, "regex",
                        "action=\"(" + Pattern.quote(written) + "\\?[^\"]*)\""));
                steps.set(i, with(steps.get(i), steps.get(i).headers(), steps.get(i).body(), "${" + name + "}"));
                break; // NOPMD 最初の1件だけを扱う
            }
        }
    }

    private static boolean asksBasic(JsonNode response) {
        for (var h : response.path("headers")) {
            if (h.path("name").asString("").equalsIgnoreCase("www-authenticate")
                    && h.path("value").asString("").stripLeading().regionMatches(true, 0, "Basic", 0, 5)) {
                return true;
            }
        }
        return false;
    }

    /** 成功した画面の見出し。200 で返るエラー画面を失敗にするために確かめる。数字を含む見出しは変わりやすいので使わない。 */
    private static String heading(int status, String mime, String body) {
        if (status / 100 != 2 || !mime.contains("html")) {
            return "";
        }
        var m = HEADING.matcher(body);
        if (!m.find()) {
            return "";
        }
        var text = m.group(1).strip();
        return text.length() < 2 || text.contains("${") || text.chars().anyMatch(Character::isDigit) ? "" : text;
    }

    /** ログインで受け取ったトークン（前の JSON の応答にある値）を送るヘッダーは、毎回取り直す。 */
    private static void linkTokens(List<Step> steps, List<String> responses) {
        for (int i = 1; i < steps.size(); i++) {
            var headers = new LinkedHashMap<>(steps.get(i).headers());
            for (var h : steps.get(i).headers().entrySet()) {
                boolean auth = h.getKey().equalsIgnoreCase("authorization");
                if (!auth && (!SECRET.matcher(h.getKey()).matches() || CSRF.matcher(h.getKey()).matches())) {
                    continue;
                }
                var value = h.getValue();
                var prefix = value.regionMatches(true, 0, "Bearer ", 0, 7) ? value.substring(0, 7) : "";
                var token = value.substring(prefix.length());
                if (token.length() < 8 || token.contains("${")) {
                    continue;
                }
                for (int j = i - 1; j >= 0; j--) {
                    var path = Correlator.jsonPath(responses.get(j), token);
                    if (path == null) {
                        continue;
                    }
                    var name = path.substring(path.lastIndexOf('.') + 1).replaceAll("[^A-Za-z0-9_]", "_");
                    var extracts = steps.get(j).extracts();
                    if (extracts.stream().noneMatch(e -> e.name().equals(name))) {
                        extracts.add(new Extract(name, "json", path));
                    }
                    headers.put(h.getKey(), prefix + "${" + name + "}");
                    break; // NOPMD 最初の1件だけを扱う
                }
            }
            steps.set(i, with(steps.get(i), headers, steps.get(i).body(), steps.get(i).path()));
        }
    }

    private static URI uri(String url) {
        try {
            var u = URI.create(url.replace(" ", "%20").replace("|", "%7C").replace("{", "%7B").replace("}", "%7D"));
            return u.getHost() != null && u.getScheme().startsWith("http") ? u : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isStatic(URI uri, String mime) {
        return STATIC_PATH.matcher(uri.getPath()).matches() || mime.startsWith("image/") || mime.startsWith("font/")
                || mime.startsWith("video/") || mime.contains("css") || mime.contains("javascript");
    }

    private static long millis(String time) {
        try {
            return OffsetDateTime.parse(time).toInstant().toEpochMilli();
        } catch (RuntimeException e) {
            try {
                return Instant.parse(time).toEpochMilli();
            } catch (RuntimeException e2) {
                return 0;
            }
        }
    }

    private static String content(JsonNode content) {
        var text = content.path("text").asText("");
        if ("base64".equals(content.path("encoding").asString(""))) {
            try {
                return new String(Base64.getDecoder().decode(text), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return "";
            }
        }
        return text;
    }

    /** 送信内容の CSRF トークンを、前の応答から取り出す形に置き換える。 */
    private static void linkCsrf(List<Step> steps, List<String> responses, List<String> warnings) {
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            var headers = new LinkedHashMap<>(step.headers());
            var body = step.body();
            for (var h : step.headers().entrySet()) {
                if (h.getKey().equalsIgnoreCase("x-xsrf-token")) {
                    headers.put(h.getKey(), "${cookie.XSRF-TOKEN}");
                } else if (CSRF.matcher(h.getKey().toLowerCase(Locale.ROOT)).matches()) {
                    var variable = extractor(steps, responses, i, "csrf", h.getValue());
                    if (variable == null) {
                        warnings.add(step.name() + ": " + h.getKey() + " の出どころが見つかりません");
                    } else {
                        headers.put(h.getKey(), "${" + variable + "}");
                    }
                }
            }
            if (body != null && !body.startsWith("{")) {
                var parts = body.split("&");
                for (int p = 0; p < parts.length; p++) {
                    var kv = parts[p].split("=", 2);
                    if (kv.length == 2 && CSRF.matcher(kv[0]).matches()) {
                        var key = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
                        var variable = extractor(steps, responses, i, key,
                                URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
                        if (variable == null) {
                            warnings.add(step.name() + ": " + key + " の出どころが見つかりません");
                        } else {
                            parts[p] = kv[0] + "=${" + variable + "}";
                        }
                    }
                }
                body = String.join("&", parts);
            }
            steps.set(i, with(step, headers, body, step.path()));
        }
    }

    /** フォームの hidden の値は、前の画面から毎回取り直す。画面の値と違う送信（JavaScript が書き換えた値）はそのまま。 */
    private static void linkHidden(List<Step> steps, List<String> responses) {
        for (int i = 1; i < steps.size(); i++) {
            var step = steps.get(i);
            var path = step.path();
            int q = path.indexOf('?');
            if (q >= 0) {
                path = path.substring(0, q + 1) + linkPairs(steps, responses, i, path.substring(q + 1));
            }
            var body = step.body();
            if (body != null && step.headers().entrySet().stream().anyMatch(h -> h.getKey().equalsIgnoreCase(
                    "content-type") && h.getValue().startsWith("application/x-www-form-urlencoded"))) {
                body = linkPairs(steps, responses, i, body);
            }
            steps.set(i, with(steps.get(i), step.headers(), body, path));
        }
    }

    private static String linkPairs(List<Step> steps, List<String> responses, int at, String text) {
        var parts = text.split("&");
        for (int p = 0; p < parts.length; p++) {
            var kv = parts[p].split("=", 2);
            if (kv.length != 2 || kv[1].isEmpty() || kv[1].contains("${")) {
                continue;
            }
            var variable = hidden(steps, responses, at, decode(kv[0]), decode(kv[1]));
            if (variable != null) {
                parts[p] = kv[0] + "=${" + variable + "}";
            }
        }
        return String.join("&", parts);
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return text;
        }
    }

    /** 直近の、この名前の hidden がある画面を見る。最初の hidden の値が送った値と同じなら、取り出しを足す。 */
    private static String hidden(List<Step> steps, List<String> responses, int before, String key,
            String value) {
        var named = Pattern.compile("(?i)\\bname\\s*=\\s*([\"'])" + Pattern.quote(key) + "\\1");
        for (int i = before - 1; i >= 0; i--) {
            var tags = INPUT_TAG.matcher(responses.get(i));
            while (tags.find()) {
                var tag = tags.group();
                if (!named.matcher(tag).find() || !tag.matches("(?is).*\\btype\\s*=\\s*[\"']?hidden\\b.*")) {
                    continue;
                }
                var start = "<input(?=[^>]*\\btype\\s*=\\s*[\"']?hidden\\b)(?=[^>]*\\bname\\s*=\\s*[\"']"
                        + Pattern.quote(key) + "[\"'])[^>]*?\\bvalue\\s*=\\s*";
                for (var regex : new String[] { "(?i)" + start + "\"([^\"]*)\"", "(?i)" + start + "'([^']*)'" }) {
                    var m = Pattern.compile(regex).matcher(responses.get(i));
                    if (m.find() && m.group(1).equals(value)) {
                        var name = key.replaceAll("[^A-Za-z0-9_]", "_");
                        var extracts = steps.get(i).extracts();
                        if (extracts.stream().noneMatch(e -> e.name().equals(name))) {
                            extracts.add(new Extract(name, "regex", regex));
                        }
                        return name;
                    }
                }
                return null; // NOPMD 最初の1件だけを扱う
            }
        }
        return null;
    }

    private static String extractor(List<Step> steps, List<String> responses, int before, String key,
            String value) {
        if (value.isEmpty()) {
            return null;
        }
        var name = key.replaceAll("[^A-Za-z0-9_]", "_");
        for (int i = before - 1; i >= 0; i--) {
            var text = responses.get(i);
            if (!text.contains(value)) {
                continue;
            }
            var candidates = new String[] {
                    "name=\"" + Pattern.quote(key) + "\"[^>]*?(?:value|content)=\"([^\"]*)\"",
                    "\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"",
                    "name=\"[^\"]*(?:csrf|xsrf|token)[^\"]*\"[^>]*?(?:value|content)=\"([^\"]*)\"" };
            for (var regex : candidates) {
                var m = Pattern.compile(regex).matcher(text);
                if (m.find() && m.group(1).equals(value)) {
                    var extracts = steps.get(i).extracts();
                    if (extracts.stream().noneMatch(e -> e.name().equals(name))) {
                        extracts.add(new Extract(name, "regex", regex));
                    }
                    return name;
                }
            }
        }
        return null;
    }

    /** パスワードや認証情報は保存せず、Secret の差し込みにする。 */
    private static Step mask(Step step, List<String> warnings, Set<String> passwords) {
        var headers = new LinkedHashMap<String, String>();
        for (var h : step.headers().entrySet()) {
            var name = h.getKey();
            boolean auth = name.equalsIgnoreCase("authorization") && !h.getValue().contains("${");
            headers.put(name, auth || isSecret(name, h.getValue()) ? secret(name, warnings) : h.getValue());
        }
        var body = step.body();
        if (body != null && body.startsWith("{")) {
            var m = JSON_FIELD.matcher(body);
            var out = new StringBuilder();
            while (m.find()) {
                var replaced = isSecret(m.group(1), m.group(2))
                        ? "\"" + m.group(1) + "\":\"" + hidden(m.group(1), warnings, passwords) + "\""
                        : m.group();
                m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(replaced));
            }
            body = m.appendTail(out).toString();
        } else if (body != null) {
            body = maskPairs(body, warnings, passwords);
        }
        var path = step.path();
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q + 1) + maskPairs(path.substring(q + 1), warnings, null);
        }
        return with(step, headers, body, path);
    }

    private static String maskPairs(String text, List<String> warnings, Set<String> passwords) {
        var parts = text.split("&");
        for (int i = 0; i < parts.length; i++) {
            var kv = parts[i].split("=", 2);
            if (kv.length == 2 && isSecret(kv[0], kv[1])) {
                parts[i] = kv[0] + "=" + hidden(kv[0], warnings, passwords);
            }
        }
        return String.join("&", parts);
    }

    private static boolean isSecret(String key, String value) {
        return SECRET.matcher(key).matches() && !CSRF.matcher(key).matches() && !value.isEmpty()
                && !value.startsWith("${");
    }

    /** 本文のパスワードは CSV の列に、そのほかは環境変数の差し込みにする。passwords が null なら、すべて環境変数。 */
    private static String hidden(String key, List<String> warnings, Set<String> passwords) {
        if (passwords == null || !PASSWORD.matcher(key).matches()) {
            return secret(key, warnings);
        }
        var name = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
        passwords.add(name);
        // ほかの注意に埋もれないように、先頭に出す
        var prompt = "【入力が必要です】パスワードは保存していません。テストデータの CSV の " + name + " の列の下の行に、値を入れてください";
        if (!warnings.contains(prompt)) {
            warnings.add(0, prompt);
        }
        return "${" + name + "}";
    }

    private static String secret(String key, List<String> warnings) {
        var name = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
        warnings.add("伏せた値があります。環境変数 GANGI_SECRET_" + name.toUpperCase(Locale.ROOT) + " を設定してください");
        return "${secret." + name + "}";
    }

    private static Step with(Step s, Map<String, String> headers, String body, String path) {
        return new Step(s.name(), s.method(), path, headers, body, s.expectStatus(), s.expectText(),
                s.extracts(), s.thinkMinMs(), s.thinkMaxMs());
    }
}
