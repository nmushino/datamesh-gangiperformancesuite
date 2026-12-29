package io.quarkusdroneshop.gangi.domain.scenario;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 画面のリストボックス（select）と、選べる値を読み取る。 */
public final class Choices {
    private static final Pattern SELECT = Pattern.compile("(?is)<select\\b([^>]*)>(.*?)</select>");
    private static final Pattern OPTION = Pattern.compile("(?is)<option\\b([^>]*)>(.*?)(?=</option>|<option\\b|$)");

    public record Option(String value, String label) {
    }

    public record Field(String name, List<Option> options) {
    }

    private Choices() {
    }

    public static List<Field> parse(String html) {
        var out = new ArrayList<Field>();
        var select = SELECT.matcher(html);
        while (select.find()) {
            var name = attribute(select.group(1), "name");
            if (name == null || name.isEmpty()) {
                continue;
            }
            var options = new ArrayList<Option>();
            var option = OPTION.matcher(select.group(2));
            while (option.find() && options.size() < 200) {
                var label = unescape(option.group(2).replaceAll("<[^>]*>", "")).strip();
                var value = attribute(option.group(1), "value");
                value = value == null ? label : value;
                // 「選んでください」のような空の値は出さない
                if (!value.isEmpty()) {
                    options.add(new Option(value, label));
                }
            }
            if (!options.isEmpty()) {
                out.add(new Field(name, options));
            }
        }
        return out;
    }

    private static String attribute(String tag, String name) {
        var m = Pattern.compile("(?i)(?:^|\\s)" + name + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))").matcher(tag);
        if (!m.find()) {
            return null;
        }
        return unescape(m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3));
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&amp;", "&");
    }
}
