package io.quarkusdroneshop.gangi.domain.monitoring;

/** 測り始めたときの人数ごとの表示時間。 */
public record RenderLevel(int users, long samples, double displayMs, double scriptMs) {
}
