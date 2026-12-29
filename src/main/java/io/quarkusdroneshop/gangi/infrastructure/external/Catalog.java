package io.quarkusdroneshop.gangi.infrastructure.external;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductStat;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.report.Report;
import tools.jackson.databind.ObjectMapper;

/**
 * テスト結果を OpenMetadata のデータプロダクトに書く。書き先はカスタムプロパティ loadTestResult。
 * トークンは環境変数 GANGI_SECRET_OPENMETADATA から読み、画面や記録には出さない。
 */
public final class Catalog {
    static final String PROPERTY = "loadTestResult";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** message は、書いた（書けなかった）理由。text は書く内容。 */
    public record Entry(String product, String text, boolean sent, boolean ok, String message) {
    }

    private Catalog() {
    }

    static String text(Report r, ProductStat p) {
        var out = new StringBuilder()
                .append(p.passed() ? "SLO 達成" : "SLO 未達").append("（").append(r.startedAt()).append(" の負荷テスト、")
                .append(r.scenarioName()).append("）\n")
                .append("到達時間 p").append(p.percentile()).append(' ').append(Stats.round(p.valueMs() / 1000)).append(
                        " 秒（基準 ").append(p.sloSeconds())
                .append(" 秒）、欠落 ").append(p.lost()).append(" / ").append(p.checked()).append(" 件（基準 ")
                .append(p.maxLostPercent()).append("%）、重複 ").append(p.duplicates()).append(" 件");
        if (p.contract()) {
            out.append("、契約違反 ").append(p.violations()).append(" / ").append(p.validated()).append(" 件");
        }
        return out.append("\n快適に使える上限 ").append(r.comfortableUsers()).append(" 人").toString();
    }

    public static List<Entry> publish(Report report, URI base, boolean send) throws InterruptedException {
        var token = System.getenv("GANGI_SECRET_OPENMETADATA");
        if (send && (token == null || token.isBlank())) {
            throw new IllegalArgumentException("環境変数 GANGI_SECRET_OPENMETADATA にトークンを設定してから起動してください");
        }
        var out = new ArrayList<Entry>();
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            for (var p : report.products()) {
                var text = text(report, p);
                if (!send) {
                    out.add(new Entry(p.name(), text, false, true, "まだ送っていません"));
                    continue;
                }
                try {
                    var error = write(http, base, token, p.name(), text);
                    out.add(new Entry(p.name(), text, true, error == null, error == null ? "反映しました" : error));
                } catch (IOException | RuntimeException e) {
                    out.add(new Entry(p.name(), text, true, false, e.getMessage()));
                }
            }
        }
        return out;
    }

    private static String write(HttpClient http, URI base, String token, String name, String text)
            throws IOException, InterruptedException {
        var root = base.toString().replaceAll("/+$", "") + "/api/v1/dataProducts/";
        var found = http.send(request(URI.create(root + "name/"
                + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20") + "?fields=extension"), token)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        if (found.statusCode() != 200) {
            return found.statusCode() == 404 ? "この名前のデータプロダクトがありません" : "取得できません: HTTP " + found.statusCode();
        }
        var product = JSON.readTree(found.body());
        // extension がまだ無ければ、入れ物ごと追加する
        var op = product.path("extension").isObject()
                ? Map.of("op", "add", "path", "/extension/" + PROPERTY, "value", text)
                : Map.of("op", "add", "path", "/extension", "value", Map.of(PROPERTY, text));
        var id = product.path("id").asString("");
        if (!id.matches("[A-Za-z0-9-]+")) {
            return "データプロダクトの ID を読めません";
        }
        var patched = http.send(request(URI.create(root + id), token)
                .header("Content-Type", "application/json-patch+json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(List.of(op)))).build(),
                HttpResponse.BodyHandlers.ofString());
        return patched.statusCode() == 200 ? null
                : "書き込めません: HTTP " + patched.statusCode() + "（カスタムプロパティ " + PROPERTY + " の定義を確認してください）";
    }

    private static HttpRequest.Builder request(URI uri, String token) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + token);
    }
}
