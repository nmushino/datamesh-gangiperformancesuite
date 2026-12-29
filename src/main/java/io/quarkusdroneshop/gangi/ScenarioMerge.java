package io.quarkusdroneshop.gangi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 2つのシナリオのステップをつないで、1つにする。値の名前が重なるときは、後のシナリオの名前を変える。 */
final class ScenarioMerge {
    private static final Pattern VAR = Pattern.compile("\\$\\{([^}]+)}");

    private ScenarioMerge() {
    }

    static Model.Scenario merge(Model.Scenario first, Model.Scenario second, String name) {
        var rows1 = Csv.parse(first.csv());
        var rows2 = Csv.parse(second.csv());
        var columns1 = columns(rows1);
        var columns2 = columns(rows2);
        // 行の少ない方は、最初の行から繰り返して使う
        int count = Math.max(rows1.size(), rows2.size());

        var taken = new LinkedHashSet<String>(columns1);
        first.steps().forEach(s -> s.extracts().forEach(e -> taken.add(e.name())));
        var used = new LinkedHashSet<String>(taken);
        used.addAll(columns2);
        second.steps().forEach(s -> s.extracts().forEach(e -> used.add(e.name())));

        // 両方の CSV にあり、どの行も同じ値の列は、1つにまとめる
        var shared = new LinkedHashSet<String>();
        for (var column : columns2) {
            if (columns1.contains(column) && java.util.stream.IntStream.range(0, count).allMatch(
                    i -> rows1.get(i % rows1.size()).get(column).equals(rows2.get(i % rows2.size()).get(column)))) {
                shared.add(column);
            }
        }
        var renames = new LinkedHashMap<String, String>();
        var names2 = new LinkedHashSet<String>(columns2);
        second.steps().forEach(s -> s.extracts().forEach(e -> names2.add(e.name())));
        for (var n : names2) {
            if (taken.contains(n) && !shared.contains(n)) {
                int i = 2;
                while (!used.add(n + "_" + i)) {
                    i++;
                }
                renames.put(n, n + "_" + i);
            }
        }

        // 対象が違うときは、後のシナリオのパスを URL にする（登録したドメインに限って送れる）
        var base2 = origin(second.baseUrl()).equals(origin(first.baseUrl())) ? ""
                : second.baseUrl().replaceAll("/+$", "");
        var steps = new ArrayList<Model.Step>();
        first.steps().forEach(s -> steps.add(step(s, steps.size(), Map.of(), "")));
        second.steps().forEach(s -> steps.add(step(s, steps.size(), renames, base2)));

        var columns = new ArrayList<String>(columns1);
        columns2.stream().filter(c -> !shared.contains(c)).forEach(c -> columns.add(renames.getOrDefault(c, c)));
        var csv = new StringBuilder();
        if (!columns.isEmpty()) {
            csv.append(line(columns));
            for (int i = 0; i < count; i++) {
                var values = new ArrayList<String>();
                for (var c : columns1) {
                    values.add(rows1.get(i % rows1.size()).get(c));
                }
                for (var c : columns2) {
                    if (!shared.contains(c)) {
                        values.add(rows2.get(i % rows2.size()).get(c));
                    }
                }
                csv.append(line(values));
            }
        }
        return new Model.Scenario(null, name, first.baseUrl(), steps, csv.toString(), null);
    }

    private static List<String> columns(List<Map<String, String>> rows) {
        return rows.isEmpty() ? List.of() : List.copyOf(rows.get(0).keySet());
    }

    private static String line(List<String> values) {
        return values.stream().map(v -> v.contains(",") || v.contains("\"") || !v.equals(v.strip())
                ? "\"" + v.replace("\"", "\"\"") + "\"" : v).collect(java.util.stream.Collectors.joining(",")) + "\n";
    }

    private static String origin(String url) {
        return url.replaceFirst("^([a-zA-Z]+://[^/?#]*).*$", "$1").toLowerCase(java.util.Locale.ROOT);
    }

    private static Model.Step step(Model.Step s, int index, Map<String, String> renames, String base) {
        var a = s.arrival();
        if (a != null) {
            var hops = a.hops().stream().map(h -> new Model.Hop(h.name(), url(h.url(), renames, base),
                    rename(h.expectText(), renames))).toList();
            a = new Model.Arrival(a.product(), url(a.url(), renames, base), rename(a.expectText(), renames),
                    rename(a.headers(), renames), a.timeoutSeconds(), a.sloSeconds(), a.maxLostPercent(),
                    a.noDuplicates(), hops, url(a.schemaUrl(), renames, base), a.schemaRoot());
        }
        var extracts = new ArrayList<Model.Extract>();
        s.extracts().forEach(e -> extracts.add(new Model.Extract(renames.getOrDefault(e.name(), e.name()), e.type(),
                e.expr())));
        // 記録で付いた「1 GET /」の番号は、つないだ後の順に振り直す
        var name = s.name() == null ? null : s.name().replaceFirst("^\\d+ (?=[A-Z]+ )", (index + 1) + " ");
        return new Model.Step(name, s.method(), url(s.path(), renames, base), rename(s.headers(), renames),
                rename(s.body(), renames), s.expectStatus(), rename(s.expectText(), renames), extracts,
                s.thinkMinMs(), s.thinkMaxMs(), s.goalSeconds(), a);
    }

    private static String url(String text, Map<String, String> renames, String base) {
        var renamed = rename(text, renames);
        return renamed != null && renamed.startsWith("/") ? base + renamed : renamed;
    }

    private static Map<String, String> rename(Map<String, String> headers, Map<String, String> renames) {
        var out = new LinkedHashMap<String, String>();
        headers.forEach((k, v) -> out.put(k, rename(v, renames)));
        return out;
    }

    private static String rename(String text, Map<String, String> renames) {
        if (text == null || renames.isEmpty()) {
            return text;
        }
        return VAR.matcher(text).replaceAll(m -> Matcher.quoteReplacement(
                "${" + renames.getOrDefault(m.group(1), m.group(1)) + "}"));
    }
}
