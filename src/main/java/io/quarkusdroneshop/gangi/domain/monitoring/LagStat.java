package io.quarkusdroneshop.gangi.domain.monitoring;

public record LagStat(String group, String topic, long first, long max, long last) {
}
