package io.quarkusdroneshop.gangi.domain.dataproduct;

/** verdict は pass / fail / unknown（評価できない）。調べていない項目は null。 */
public record ProductCheck(String name, String table, String verdict, Long rows, Long delaySeconds,
        int maxDelaySeconds, Long duplicates, Long sent, Long lost, String note) {
}
