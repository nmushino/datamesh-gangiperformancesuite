package io.quarkusdroneshop.gangi.infrastructure.http;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.domain.scenario.Templates;
import tools.jackson.databind.JsonNode;

/** CSV の1行を使って、送る内容と（実行した場合は）応答を見せる。認証情報は伏せる。 */
public final class Preview {
    static final int ROWS = 20;
    private static final int TEXT = 2000;
    /** 画面として描く HTML の上限（文字数）。 */
    private static final int PAGE = 500_000;
    private static final String MASK = "••••";
    private static final Pattern VAR = Pattern.compile("\\$\\{([A-Za-z0-9_.\\-]+)}");
    private static final Pattern HIDDEN = Pattern.compile("(?i)authorization|cookie|.*(token|secret|api-?key).*");

    public record StepView(String name, String method, String url, Map<String, String> headers, String body,
            Integer status,
            Double ms, Boolean ok, String error, String response, String page) {
    }

    public record Result(int row, int rowCount, List<String> columns, List<List<String>> rows, boolean sent,
            List<StepView> steps) {
    }

    private Preview() {
    }

    public static Map<String, String> vars(List<Map<String, String>> rows, int row) {
        if (row < 0 || row > 0 && row >= rows.size()) {
            throw new IllegalArgumentException("CSV にその行はありません");
        }
        var vars = new LinkedHashMap<String, String>();
        if (!rows.isEmpty()) {
            vars.putAll(rows.get(row));
        }
        vars.put("vu", String.valueOf(row + 1));
        vars.put("iteration", "1");
        return vars;
    }

    public static Result result(List<Map<String, String>> rows, int row, boolean sent, List<StepView> steps) {
        var columns = rows.isEmpty() ? List.<String>of() : List.copyOf(rows.getFirst().keySet());
        var data = new ArrayList<List<String>>();
        rows.stream().limit(ROWS).forEach(r -> data.add(List.copyOf(r.values())));
        return new Result(row, rows.size(), columns, data, sent, steps);
    }

    /** 送らずに差し込みだけを行う。応答から取り出す値は ${名前} のまま残る。 */
    public static StepView dry(Scenario s, Step step, Map<String, String> vars) {
        var headers = new LinkedHashMap<String, String>();
        if (step.headers() != null) {
            step.headers().forEach((k, v) -> headers.put(k, fill(v, vars, false)));
        }
        boolean form = headers.entrySet().stream().anyMatch(h -> h.getKey().equalsIgnoreCase("content-type")
                && h.getValue().contains("x-www-form-urlencoded"));
        var base = s.baseUrl().replaceAll("/+$", "");
        return new StepView(step.name(), step.method(), (absolute(step.path()) ? "" : base) + fill(step.path(), vars,
                true), hide(headers),
                fill(step.body(), vars, form), null, null, null, null, null, null);
    }

    /** 画面での再生に渡す内容。CSV の値と秘密の値を入れ、応答から取り出す値は ${名前} のまま残す。 */
    public static List<Map<String, Object>> replay(Scenario s, Map<String, String> vars) {
        var base = s.baseUrl().replaceAll("/+$", "");
        var steps = new ArrayList<Map<String, Object>>();
        for (var step : s.steps()) {
            var headers = new LinkedHashMap<String, String>();
            if (step.headers() != null) {
                step.headers().forEach((k, v) -> {
                    if (!k.matches("(?i)host|connection|content-length|expect|upgrade|cookie")) {
                        headers.put(k, fill(v, vars, false, false));
                    }
                });
            }
            boolean form = headers.entrySet().stream().anyMatch(h -> h.getKey().equalsIgnoreCase("content-type")
                    && h.getValue().contains("x-www-form-urlencoded"));
            var map = new LinkedHashMap<String, Object>();
            map.put("name", step.name());
            map.put("method", step.method());
            map.put("url", (absolute(step.path()) ? "" : base) + fill(step.path(), vars, true, false));
            map.put("base", base);
            map.put("headers", headers);
            map.put("body", fill(step.body(), vars, form, false));
            map.put("expectStatus", step.expectStatus());
            map.put("expectText", step.expectText());
            map.put("extracts", step.extracts() == null ? List.of() : step.extracts());
            steps.add(map);
        }
        return steps;
    }

    /** URL を書いたパスと、パス全体が取り出した値のものは、対象の URL を前に付けない。 */
    private static boolean absolute(String path) {
        return path.matches("(?i)(https?://|\\$\\{[^}]+}$).*");
    }

    public static StepView sent(Step step, ScenarioClient.Exchange e, ScenarioClient.Result r) {
        var url = e == null ? step.path() : e.url();
        return new StepView(step.name(), step.method(), scrub(url), e == null ? Map.of() : hide(e.headers()),
                e == null ? null : scrub(e.body()), r.status() == 0 ? null : r.status(), Stats.round(r.nanos() / 1e6),
                r.ok(), r.error(), e == null ? null : cut(scrub(e.response())),
                e == null || !e.html() || e.response().length() > PAGE ? null : scrub(e.response()));
    }

    /** 画面での再生の結果を、「この行で実行」と同じ形にする。 */
    public static StepView replayed(JsonNode n) {
        var headers = new LinkedHashMap<String, String>();
        n.path("headers").properties().forEach(e -> headers.put(e.getKey(), e.getValue().asString("")));
        var response = n.path("response").asString(null);
        boolean html = n.path("html").asBoolean(false) && response != null && response.length() <= PAGE;
        double ms = n.path("ms").asDouble(-1);
        return new StepView(n.path("name").asString(""), n.path("method").asString(""),
                scrub(n.path("url").asString("")),
                hide(headers), scrub(n.path("body").asString(null)),
                n.has("status") ? n.path("status").asInt(0) : null, ms < 0 ? null : Stats.round(ms),
                n.has("ok") ? n.path("ok").asBoolean(false) : null, n.path("error").asString(null),
                cut(scrub(response)), html ? scrub(response) : null);
    }

    private static String fill(String text, Map<String, String> vars, boolean encode) {
        return fill(text, vars, encode, true);
    }

    private static String fill(String text, Map<String, String> vars, boolean encode, boolean mask) {
        if (text == null) {
            return null;
        }
        var m = VAR.matcher(text);
        var out = new StringBuilder();
        while (m.find()) {
            var name = m.group(1);
            var value = !name.startsWith("secret.") ? vars.get(name) : mask ? MASK : Templates.secret(name);
            if (value != null && encode && !value.equals(MASK)) {
                value = URLEncoder.encode(value, StandardCharsets.UTF_8);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? m.group() : value));
        }
        return m.appendTail(out).toString();
    }

    private static Map<String, String> hide(Map<String, String> headers) {
        var out = new LinkedHashMap<String, String>();
        headers.forEach((k, v) -> out.put(k, HIDDEN.matcher(k).matches() ? MASK : scrub(v)));
        return out;
    }

    /** 環境変数で渡した秘密の値が、そのまま画面に出ないようにする。 */
    private static String scrub(String text) {
        if (text == null) {
            return null;
        }
        for (var e : System.getenv().entrySet()) {
            if (e.getKey().startsWith("GANGI_SECRET_") && e.getValue().length() >= 4) {
                text = text.replace(e.getValue(), MASK)
                        .replace(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8), MASK);
            }
        }
        return text;
    }

    private static String cut(String text) {
        return text == null || text.length() <= TEXT ? text : text.substring(0, TEXT) + "…（以下省略）";
    }
}
