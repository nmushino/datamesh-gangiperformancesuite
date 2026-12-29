package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductStat;

/** 負荷をかけていないドメインへの影響。時間はミリ秒。 */
public record WatchStat(String name, String baseUrl, long baselineRequests, double baselineP95Ms,
        double baselineErrorPercent, long loadRequests, double loadP95Ms, double loadErrorPercent,
        List<ProductStat> products, boolean degraded) {
}
