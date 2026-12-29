package io.quarkusdroneshop.gangi.domain.load;

/** シナリオごとの結果。runs は最後まで実行したか、失敗で打ち切った回数。weight は指定した割合（%）。 */
public record ScenarioStat(String name, int weight, long runs, long failed) {
}
