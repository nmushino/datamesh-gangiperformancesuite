package io.quarkusdroneshop.gangi.domain.scenario;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 後の送信で使う値が、前の応答のどこにあるかを探す（引き継ぎの候補）。 */
public final class Correlator {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern UUID = Pattern.compile("(?i)[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}");
    private static final int LIMIT = 50;

    public record Response(String body, String location) {
    }

    /**
     * step は値を最初に送るステップ、source は値が現れる応答のステップ（0 始まり、毎回作る値は -1）。
     * raw は送信内容に書かれている形。
     */
    public record Candidate(int step, int source, String name, String type, String expr, String value, String raw) {
    }

    private record Used(String key, String value, String raw) {
    }

    private Correlator() {
    }

    public static List<Candidate> find(List<Step> steps, List<Response> responses) {
        var found = new ArrayList<Candidate>();
        var seen = new HashSet<String>();
        var names = new HashSet<String>();
        names.add("uuid");
        steps.forEach(s -> s.extracts().forEach(e -> names.add(e.name())));
        var sent = new StringBuilder();
        for (int j = 0; j < steps.size() && found.size() < LIMIT; j++) {
            for (var used : values(steps.get(j))) {
                if (!worthCarrying(used.value()) || !seen.add(used.value())) {
                    continue;
                }
                // 先に送っていた値は利用者の入力とみなし、応答に同じ値があっても引き継がない
                if (sent.indexOf(used.value()) >= 0) {
                    continue;
                }
                var candidate = source(used, j, responses, names);
                if (candidate == null && UUID.matcher(used.value()).matches() && occurrences(steps, used.raw()) == 1) {
                    candidate = new Candidate(j, -1, "uuid", "uuid", "", used.value(), used.raw());
                }
                if (candidate != null) {
                    found.add(candidate);
                }
            }
            var step = steps.get(j);
            sent.append(decode(step.path())).append('\n').append(step.body() == null ? "" : decode(step.body()))
                    .append('\n');
        }
        return found;
    }

    private static boolean worthCarrying(String value) {
        // 短い値や普通の単語は、偶然の一致が多いので除く
        return value.length() >= 4 && value.length() <= 2000 && !value.contains("${") && !value.contains("\n")
                && (value.chars().anyMatch(Character::isDigit) || value.length() >= 16);
    }

    private static int occurrences(List<Step> steps, String raw) {
        int count = 0;
        for (var s : steps) {
            var text = s.path() + "\n" + (s.body() == null ? "" : s.body()) + "\n" + String.join("\n",
                    s.headers().values());
            for (int at = text.indexOf(raw); at >= 0; at = text.indexOf(raw, at + 1)) {
                count++;
            }
        }
        return count;
    }

    private static List<Used> values(Step step) {
        var used = new ArrayList<Used>();
        int q = step.path().indexOf('?');
        var path = q < 0 ? step.path() : step.path().substring(0, q);
        for (var segment : path.split("/")) {
            used.add(new Used("id", decode(segment), segment));
        }
        if (q >= 0) {
            pairs(step.path().substring(q + 1), used);
        }
        var body = step.body();
        if (body != null && (body.startsWith("{") || body.startsWith("["))) {
            try {
                fields("id", JSON.readTree(body), used);
            } catch (RuntimeException e) {
                // JSON でなければ調べない
            }
        } else if (body != null) {
            pairs(body, used);
        }
        return used;
    }

    private static void pairs(String text, List<Used> used) {
        for (var part : text.split("&")) {
            var kv = part.split("=", 2);
            if (kv.length == 2) {
                used.add(new Used(decode(kv[0]), decode(kv[1]), kv[1]));
            }
        }
    }

    private static void fields(String key, JsonNode node, List<Used> used) {
        if (node.isObject()) {
            node.properties().forEach(p -> fields(p.getKey(), p.getValue(), used));
        } else if (node.isArray()) {
            node.forEach(child -> fields(key, child, used));
        } else if (node.isString() || node.isIntegralNumber()) {
            var value = node.asString();
            used.add(new Used(key, value, value));
        }
    }

    private static Candidate source(Used used, int step, List<Response> responses, HashSet<String> names) {
        for (int i = 0; i < step; i++) {
            var response = responses.get(i);
            if (used.value().equals(response.location())) {
                return candidate(used, step, i, "header", "Location", names);
            }
            var body = response.body();
            if (!body.contains(used.value())) {
                continue;
            }
            var path = jsonPath(body, used.value());
            if (path != null) {
                return candidate(used, step, i, "json", path, names);
            }
            var regex = regex(body, used);
            if (regex != null) {
                return candidate(used, step, i, "regex", regex, names);
            }
        }
        return null;
    }

    private static Candidate candidate(Used used, int step, int source, String type, String expr,
            HashSet<String> names) {
        var base = used.key().replaceAll("[^A-Za-z0-9_]", "_");
        base = base.isEmpty() ? "value" : base;
        var name = base;
        for (int n = 2; !names.add(name); n++) {
            name = base + "_" + n;
        }
        return new Candidate(step, source, name, type, expr, used.value(), used.raw());
    }

    public static String jsonPath(String body, String value) {
        var text = body.stripLeading();
        if (!text.startsWith("{") && !text.startsWith("[")) {
            return null;
        }
        try {
            return search(JSON.readTree(text), value, "");
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String search(JsonNode node, String value, String path) {
        if (node.isObject()) {
            for (var p : node.properties()) {
                // 名前に . や空白があると式で表せない
                if (p.getKey().matches("[^.\\s]+")) {
                    var found = search(p.getValue(), value, path + p.getKey() + ".");
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                var found = search(node.get(i), value, path + i + ".");
                if (found != null) {
                    return found;
                }
            }
        } else if (!path.isEmpty() && value.equals(node.asString(null))) {
            return path.substring(0, path.length() - 1);
        }
        return null;
    }

    /** 直前の文字を目印にする。最初の一致がその値になる式だけを返す。 */
    private static String regex(String body, Used used) {
        var key = Pattern.quote(used.key());
        var options = new ArrayList<String>();
        options.add("name=\"" + key + "\"[^>\\n]*?(?:value|content)=\"([^\"]*)\"");
        int at = body.indexOf(used.value());
        for (int length : new int[] { 24, 48 }) {
            var prefix = body.substring(Math.max(0, at - length), at);
            prefix = prefix.substring(prefix.lastIndexOf('\n') + 1).stripLeading();
            if (prefix.length() >= 3) {
                options.add(Pattern.quote(prefix) + "([^\"'<>&?#/\\s]+)");
            }
        }
        for (var regex : options) {
            var m = Pattern.compile(regex).matcher(body);
            if (m.find() && m.group(1).equals(used.value())) {
                return regex;
            }
        }
        return null;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return text;
        }
    }
}
