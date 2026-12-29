package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.Map;

/** コンシューマーラグの取得元。url は Kafka Exporter の /metrics か、Prometheus の問い合わせ URL。 */
public record Lag(String url, String metric, String group, Long maxLag, Map<String, String> headers, String name) {
    public Lag {
        name = name == null ? "" : name.strip();
        metric = metric == null || metric.isBlank() ? "kafka_consumergroup_lag" : metric.strip();
        group = group == null ? "" : group.strip();
        headers = headers == null ? Map.of() : headers;
    }
}
