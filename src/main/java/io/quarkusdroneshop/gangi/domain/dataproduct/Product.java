package io.quarkusdroneshop.gangi.domain.dataproduct;

import java.util.List;

/**
 * 評価するデータプロダクト。loadEffect は increase（負荷で増える）/ sometimes / none。
 * keyColumns が空なら重複、orderIdColumn が空なら欠落を調べない。
 */
public record Product(String id, String name, String table, String timeColumn, List<String> keyColumns,
        List<String> columns, String loadEffect, String orderIdColumn, Integer maxDelaySeconds, String site) {
    public Product {
        site = site == null ? "" : site.strip();
        timeColumn = timeColumn == null ? "" : timeColumn;
        keyColumns = keyColumns == null ? List.of() : keyColumns;
        columns = columns == null ? List.of() : columns;
        loadEffect = loadEffect == null ? "increase" : loadEffect;
        orderIdColumn = orderIdColumn == null ? "" : orderIdColumn;
        maxDelaySeconds = maxDelaySeconds == null ? 120 : maxDelaySeconds;
    }
}
