package io.quarkusdroneshop.gangi.domain.monitoring;

public record VolumeStat(String claim, double firstPercent, double maxPercent, double lastPercent) {
}
