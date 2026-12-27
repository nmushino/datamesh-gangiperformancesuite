package io.quarkusdroneshop.kaidan;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/** Playwright などが書き出す HAR を、軽いHTTPシナリオにする。 */
public final class HarImporter {
    private static final Pattern STATIC_PATH = Pattern.compile(
            "(?i).*\\.(css|js|mjs|map|png|jpe?g|gif|svg|webp|ico|woff2?|ttf|otf|mp4|webm)$");
    private static final Pattern CSRF = Pattern.compile("(?i).*(csrf|xsrf|^_token$|authenticity_token).*");
    private static final Pattern SECRET = Pattern.compile("(?i).*(passw|passwd|secret|token|api[_-]?key).*");
    private static final Pattern JSON_FIELD = Pattern.compile("\"([^\"\\\\]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    public record Imported(String baseUrl, List<Model.Step> steps, int skipped, List<String> warnings,
            List<Correlator.Candidate> candidates) {
    }

    private HarImporter() {
    }

    public static Imported parse(JsonNode har, boolean skipStatic, boolean mask, boolean detectCsrf) {
        var entries = har.path("log").path("entries");
        if (!entries.isArray() || entries.isEmpty()) {
            throw new IllegalArgumentException("HAR に通信がありません");
        }
        var steps = new ArrayList<Model.Step>();
        var responses = new ArrayList<String>();
        var locations = new ArrayList<String>();
        var warnings = new ArrayList<String>();
        String origin = null;
        int skipped = 0;
        long previousEnd = 0;
        for (var entry : entries) {
            var request = entry.path("request");
            var response = entry.path("response");
            var uri = uri(request.path("url").asString(""));
            var method = request.path("method").asText("GET");
            var mime = response.path("content").path("mimeType").asText("").toLowerCase(Locale.ROOT);
            if (uri == null || method.equals("OPTIONS") || (skipStatic && isStatic(uri, mime))) {
                skipped++;
                continue;
            }
            var thisOrigin = uri.getScheme() + "://" + uri.getRawAuthority();
            if (origin == null) {
                origin = thisOrigin;
            } else if (!origin.equals(thisOrigin)) {
                skipped++;
                continue;
            }
            var path = (uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            var headers = new LinkedHashMap<String, String>();
            for (var h : request.path("headers")) {
                var name = h.path("name").asString("");
                var lower = name.toLowerCase(Locale.ROOT);
                if (lower.equals("content-type") || lower.equals("accept") || lower.equals("x-requested-with")
                        || lower.equals("authorization") || CSRF.matcher(lower).matches()) {
                    headers.put(name, h.path("value").asString(""));
                }
            }
            var body = request.path("postData").path("text").asString(null);
            long started = millis(entry.path("startedDateTime").asString(""));
            long gap = previousEnd == 0 || started == 0 ? 1000 : Math.min(10_000, Math.max(0, started - previousEnd));
            previousEnd = started == 0 ? 0 : started + (long) entry.path("time").asDouble(0);
            if (!steps.isEmpty()) {
                var last = steps.remove(steps.size() - 1);
                steps.add(new Model.Step(last.name(), last.method(), last.path(), last.headers(), last.body(),
                        last.expectStatus(), last.expectText(), last.extracts(), (int) (gap / 2),
                        (int) (gap * 3 / 2)));
            }
            int status = response.path("status").asInt(0);
            steps.add(new Model.Step((steps.size() + 1) + " " + method + " " + uri.getPath(), method, path, headers,
                    body, status <= 0 || status == 304 ? "200" : String.valueOf(status), "", new ArrayList<>(),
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
            linkCsrf(steps, responses, warnings);
        }
        if (mask) {
            steps.replaceAll(s -> mask(s, warnings));
        }
        var seen = new ArrayList<Correlator.Response>();
        for (int i = 0; i < responses.size(); i++) {
            seen.add(new Correlator.Response(responses.get(i), locations.get(i)));
        }
        return new Imported(origin, steps, skipped, warnings.stream().distinct().toList(),
                Correlator.find(steps, seen));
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
    private static void linkCsrf(List<Model.Step> steps, List<String> responses, List<String> warnings) {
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

    private static String extractor(List<Model.Step> steps, List<String> responses, int before, String key,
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
                        extracts.add(new Model.Extract(name, "regex", regex));
                    }
                    return name;
                }
            }
        }
        return null;
    }

    /** パスワードや認証情報は保存せず、Secret の差し込みにする。 */
    private static Model.Step mask(Model.Step step, List<String> warnings) {
        var headers = new LinkedHashMap<String, String>();
        for (var h : step.headers().entrySet()) {
            boolean auth = h.getKey().equalsIgnoreCase("authorization") && !h.getValue().contains("${");
            headers.put(h.getKey(), auth ? secret("authorization", warnings) : h.getValue());
        }
        var body = step.body();
        if (body != null && body.startsWith("{")) {
            var m = JSON_FIELD.matcher(body);
            var out = new StringBuilder();
            while (m.find()) {
                var replaced = isSecret(m.group(1), m.group(2))
                        ? "\"" + m.group(1) + "\":\"" + secret(m.group(1), warnings) + "\""
                        : m.group();
                m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(replaced));
            }
            body = m.appendTail(out).toString();
        } else if (body != null) {
            body = maskPairs(body, warnings);
        }
        var path = step.path();
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q + 1) + maskPairs(path.substring(q + 1), warnings);
        }
        return with(step, headers, body, path);
    }

    private static String maskPairs(String text, List<String> warnings) {
        var parts = text.split("&");
        for (int i = 0; i < parts.length; i++) {
            var kv = parts[i].split("=", 2);
            if (kv.length == 2 && isSecret(kv[0], kv[1])) {
                parts[i] = kv[0] + "=" + secret(kv[0], warnings);
            }
        }
        return String.join("&", parts);
    }

    private static boolean isSecret(String key, String value) {
        return SECRET.matcher(key).matches() && !CSRF.matcher(key).matches() && !value.isEmpty()
                && !value.startsWith("${");
    }

    private static String secret(String key, List<String> warnings) {
        var name = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
        warnings.add("伏せた値があります。環境変数 KAIDAN_SECRET_" + name.toUpperCase(Locale.ROOT) + " を設定してください");
        return "${secret." + name + "}";
    }

    private static Model.Step with(Model.Step s, Map<String, String> headers, String body, String path) {
        return new Model.Step(s.name(), s.method(), path, headers, body, s.expectStatus(), s.expectText(),
                s.extracts(), s.thinkMinMs(), s.thinkMaxMs());
    }
}
