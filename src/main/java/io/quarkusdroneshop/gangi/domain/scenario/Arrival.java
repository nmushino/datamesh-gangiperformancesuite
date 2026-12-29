package io.quarkusdroneshop.gangi.domain.scenario;

import java.util.List;
import java.util.Map;

/**
 * データ到達の確認。ステップが成功したあと、url に expectText が現れるまで問い合わせる。
 * url は対象からのパスか、登録したドメインの URL。
 */
public record Arrival(String product, String url, String expectText, Map<String, String> headers,
        Integer timeoutSeconds, Double sloSeconds, Double maxLostPercent, Boolean noDuplicates, List<Hop> hops,
        String schemaUrl, String schemaRoot) {
    public Arrival(String product, String url, String expectText, Map<String, String> headers,
            Integer timeoutSeconds, Double sloSeconds, Double maxLostPercent, Boolean noDuplicates) {
        this(product, url, expectText, headers, timeoutSeconds, sloSeconds, maxLostPercent, noDuplicates, null,
                null, null);
    }

    public Arrival {
        hops = hops == null ? List.of() : hops;
        schemaUrl = schemaUrl == null ? "" : schemaUrl.strip();
        schemaRoot = schemaRoot == null ? "" : schemaRoot.strip();
        expectText = expectText == null ? "" : expectText;
        headers = headers == null ? Map.of() : headers;
        timeoutSeconds = timeoutSeconds == null ? 30 : timeoutSeconds;
        sloSeconds = sloSeconds == null ? 5 : sloSeconds;
        maxLostPercent = maxLostPercent == null ? 0 : maxLostPercent;
        noDuplicates = noDuplicates != null && noDuplicates;
    }
}
