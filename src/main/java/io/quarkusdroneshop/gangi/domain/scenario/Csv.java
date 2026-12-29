package io.quarkusdroneshop.gangi.domain.scenario;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 1行目を項目名にする CSV（"..." の引用に対応、改行を含む値は非対応）。 */
public final class Csv {
    private Csv() {
    }

    public static List<Map<String, String>> parse(String csv) {
        var rows = new ArrayList<Map<String, String>>();
        if (csv == null || csv.isBlank()) {
            return rows;
        }
        var lines = csv.replace("\uFEFF", "").lines().filter(l -> !l.isBlank()).toList();
        var names = split(lines.get(0));
        for (var line : lines.subList(1, lines.size())) {
            var values = split(line);
            var row = new LinkedHashMap<String, String>();
            for (int i = 0; i < names.size(); i++) {
                row.put(names.get(i).strip(), i < values.size() ? values.get(i) : "");
            }
            rows.add(row);
        }
        return rows;
    }

    private static List<String> split(String line) {
        var out = new ArrayList<String>();
        var cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted && c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                cell.append('"');
                i++;
            } else if (c == '"') {
                quoted = !quoted;
            } else if (c == ',' && !quoted) {
                out.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        out.add(cell.toString());
        return out;
    }
}
