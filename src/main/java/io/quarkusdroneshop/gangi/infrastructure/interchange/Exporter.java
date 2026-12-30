package io.quarkusdroneshop.gangi.infrastructure.interchange;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import io.quarkusdroneshop.gangi.domain.report.Report;

/** レポートの CSV / HTML / JUnit 書き出し。 */
public final class Exporter {
    private Exporter() {
    }

    public static String csv(Report r) {
        var out = new StringBuilder(
                "\uFEFFusers,seconds,requests,rps,avg_ms,p90_ms,p95_ms,error_percent,result,phase\n");
        for (var s : r.stages()) {
            out.append(s.users()).append(',').append(s.seconds()).append(',').append(s.requests()).append(',')
                    .append(s.rps()).append(',').append(s.avgMs()).append(',')
                    .append(s.p90Ms() == null ? "" : s.p90Ms()).append(',').append(s.p95Ms()).append(',')
                    .append(s.errorPercent()).append(',').append(s.ok() ? "OK" : "NG").append(',')
                    .append(s.phase() == null ? "" : s.phase()).append('\n');
        }
        return out.toString();
    }

    /** 付けたレポート名があれば、シナリオ名の代わりに使う。 */
    private static String name(Report r) {
        return r.title().isEmpty() ? r.scenarioName() : r.title();
    }

    public static String junit(Report r) {
        var c = r.config();
        var failure = r.passed() ? ""
                : "<failure message=\"" + escape("目標 " + c.targetUsers() + "人に対し、快適に使える上限は "
                        + r.comfortableUsers() + "人") + "\"/>";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite name=\"gangi\" tests=\"1\" failures=\""
                + (r.passed() ? 0 : 1) + "\" time=\"" + r.durationSeconds()
                        + "\">\n  <testcase classname=\"gangi\" name=\""
                + escape(name(r)) + "\" time=\"" + r.durationSeconds() + "\">" + failure
                + "</testcase>\n</testsuite>\n";
    }

    /** 画面と同じ表示を、1つのファイルだけで開ける形にする。 */
    /**
     * features は画面の設定（色分けの基準など）の JSON。無いと、書き出した画面の描画が止まる。
     * 離脱の試算はサーバーで計算するため、書き出しには含めない。
     */
    public static String html(Report r, String json, String previous, String features, boolean dataMesh) {
        // </script> がデータに含まれても、そこでスクリプトが終わらないようにする
        var data = json.replace("<", "\\u003c");
        var base = previous.replace("<", "\\u003c");
        var settings = features.replace("<", "\\u003c");
        return "<!doctype html><html lang=\"ja\"><head><meta charset=\"utf-8\"><title>負荷レポート " + escape(name(r))
                + "</title><style>" + resource("app.css") + "</style></head><body" + (dataMesh ? ""
                        : " class=\"no-mesh\"") + "><main id=\"view\"></main><script>"
                + "window.gangiFeatures = " + settings + ";\n" + resource("report.js")
                        + "\nconst view = document.getElementById('view');\nview.innerHTML = reportHtml("
                + data + ", '', " + base + ");\nbindTabs(view);</script></body></html>\n";
    }

    private static String resource(String name) {
        try (var in = Exporter.class.getResourceAsStream("/META-INF/resources/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
