package io.quarkusdroneshop.gangi.domain.scenario;

/** 複数のシナリオを混ぜるときの1本分。weight は実行割合。 */
public record Mix(String scenarioId, int weight) {
}
