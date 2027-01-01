package io.quarkusdroneshop.gangi.domain.scenario;

import java.util.List;
import java.util.Map;

/** 記録したときの画面の操作。プレビューの「画面で実行」で再現する。負荷では使わない。 */
public record ScreenActions(List<Action> items) {

    public record Action(String type, String selector, String tag, String name, String text, String value,
            Boolean checked, Boolean secret, String url) {

        private Action withValue(String changed) {
            return new Action(type, selector, tag, name, text, changed, checked, secret, url);
        }
    }

    /**
     * CSV の行の値にした操作。パスワードは記録していないので、欄の名前の列を使う。
     * ほかの入力は、1行目と同じ値を記録していれば、選んだ行の値にする。
     */
    public List<Action> filled(Map<String, String> first, Map<String, String> row) {
        return items.stream().map(a -> {
            if (Boolean.TRUE.equals(a.secret())) {
                return a.withValue(row.getOrDefault(a.name(), ""));
            }
            if (a.value() == null || a.value().isEmpty()
                    || !("fill".equals(a.type()) || "select".equals(a.type()))) {
                return a;
            }
            return first.entrySet().stream().filter(e -> a.value().equals(e.getValue())).findFirst()
                    .map(e -> a.withValue(row.getOrDefault(e.getKey(), a.value()))).orElse(a);
        }).toList();
    }
}
