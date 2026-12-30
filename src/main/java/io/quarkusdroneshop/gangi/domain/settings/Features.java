package io.quarkusdroneshop.gangi.domain.settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 使う機能の切り替え。dataMesh が false なら、データメッシュ向けの確認を行わず、表示もしない。 */
/**
 * missPercent はレポートの色分けで、目標の超過がこの割合（%）未満ならオレンジ、以上なら赤。
 * renderGapMillis は、応答の受信から表示の完了までがこの時間以上なら赤文字にする。どちらも合否には使わない。
 * maxUsers は、テストで指定できる最大ユーザー数の上限。null なら起動時の設定（gangi.max-users）。
 * allLeaveSeconds は、離脱の試算の「厳しめ」で全員が離れるとする秒数（調査の値ではない仮定）。
 * lossTarget は機会損失の試算の対象。public は離脱、internal は待ち時間の人件費で試算する。
 * operationsPerHour、hourlyCost（円）、baseSeconds は internal で使う。
 * midIncreases は、離脱の試算の「中」で使う増加率（%）。順に 3、5、6、7、10秒の値。
 */
public record Features(Boolean dataMesh, Integer missPercent, Integer renderGapMillis, Integer maxUsers,
        Integer bouncePercent, Integer visitorsPerHour, Double buyPercent, Integer orderAmount, Boolean lossEstimate,
        List<Double> midIncreases, Integer allLeaveSeconds,
        String lossTarget, Integer operationsPerHour, Integer hourlyCost, Double baseSeconds) {
    /** 公開調査の値。7秒以外は二次情報（docs/abandonment-research.md）。 */
    public static final List<Double> DEFAULT_MID_INCREASES = List.of(32.0, 90.0, 106.0, 113.0, 123.0);

    public Features {
        dataMesh = dataMesh == null || dataMesh;
        missPercent = missPercent == null ? 50 : missPercent;
        renderGapMillis = renderGapMillis == null ? 500 : renderGapMillis;
        // 離脱の試算の前提。訪問数、購入率、単価は、入力がなければ計算しない
        bouncePercent = bouncePercent == null ? 30 : bouncePercent;
        lossEstimate = lossEstimate == null || lossEstimate;
        allLeaveSeconds = allLeaveSeconds == null ? 20 : allLeaveSeconds;
        lossTarget = lossTarget == null ? "public" : lossTarget;
        baseSeconds = baseSeconds == null ? 1.0 : baseSeconds;
        midIncreases = midIncreases == null ? DEFAULT_MID_INCREASES : filled(midIncreases);
    }

    /** 空欄の点は公開調査の値にする。件数や値の誤りは、保存するときに調べる。 */
    private static List<Double> filled(List<Double> values) {
        var filled = new ArrayList<>(values);
        for (int i = 0; i < Math.min(filled.size(), DEFAULT_MID_INCREASES.size()); i++) {
            if (filled.get(i) == null) {
                filled.set(i, DEFAULT_MID_INCREASES.get(i));
            }
        }
        return Collections.unmodifiableList(filled);
    }
}
