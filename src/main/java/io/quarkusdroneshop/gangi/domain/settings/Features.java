package io.quarkusdroneshop.gangi.domain.settings;

/** 使う機能の切り替え。dataMesh が false なら、データメッシュ向けの確認を行わず、表示もしない。 */
/**
 * missPercent はレポートの色分けで、目標の超過がこの割合（%）未満ならオレンジ、以上なら赤。
 * renderGapMillis は、応答の受信から表示の完了までがこの時間以上なら赤文字にする。どちらも合否には使わない。
 * maxUsers は、テストで指定できる最大ユーザー数の上限。null なら起動時の設定（gangi.max-users）。
 */
public record Features(Boolean dataMesh, Integer missPercent, Integer renderGapMillis, Integer maxUsers,
        Integer bouncePercent, Integer visitorsPerHour, Double buyPercent, Integer orderAmount, Boolean lossEstimate) {
    public Features {
        dataMesh = dataMesh == null || dataMesh;
        missPercent = missPercent == null ? 50 : missPercent;
        renderGapMillis = renderGapMillis == null ? 500 : renderGapMillis;
        // 離脱の試算の前提。訪問数、購入率、単価は、入力がなければ計算しない
        bouncePercent = bouncePercent == null ? 30 : bouncePercent;
        lossEstimate = lossEstimate == null || lossEstimate;
    }
}
