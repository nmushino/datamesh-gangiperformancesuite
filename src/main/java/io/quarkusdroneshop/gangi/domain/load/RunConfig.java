package io.quarkusdroneshop.gangi.domain.load;

import java.util.List;
import io.quarkusdroneshop.gangi.domain.monitoring.Lag;
import io.quarkusdroneshop.gangi.domain.scenario.Mix;

public record RunConfig(String scenarioId, int startUsers, int maxUsers, int minIncrement, int maxIncrement,
        int stepSeconds, long seed, double goalP95Seconds, double maxErrorPercent, int targetUsers,
        boolean autoStop, boolean consent, List<String> targetIds, String mode, Integer precision, Integer repeats,
        Integer cooldownSeconds, Integer soakSeconds, Integer percentile, Integer maxSeconds, List<Mix> mix,
        Boolean thinking, List<String> watchIds, Integer baselineSeconds, Lag lag, List<String> diskIds,
        List<String> productIds, Integer settleSeconds, String orderIdVar, Boolean scheduled, Boolean render,
        List<Lag> lags) {
    /** 定期実行かどうかを付け直した条件。画面からの実行は false にする。 */
    public RunConfig startedBySchedule(boolean value) {
        return new RunConfig(scenarioId, startUsers, maxUsers, minIncrement, maxIncrement, stepSeconds, seed,
                goalP95Seconds, maxErrorPercent, targetUsers, autoStop, consent, targetIds, mode, precision, repeats,
                cooldownSeconds, soakSeconds, percentile, maxSeconds, mix, thinking, watchIds, baselineSeconds, lag,
                diskIds, productIds, settleSeconds, orderIdVar, value, render, lags);
    }

    /** データメッシュ向けの確認を外した条件。 */
    public RunConfig withoutDataMesh() {
        return new RunConfig(scenarioId, startUsers, maxUsers, minIncrement, maxIncrement, stepSeconds, seed,
                goalP95Seconds, maxErrorPercent, targetUsers, autoStop, consent, targetIds, mode, precision, repeats,
                cooldownSeconds, soakSeconds, percentile, maxSeconds, mix, thinking, List.of(), baselineSeconds, null,
                diskIds, List.of(), settleSeconds, orderIdVar, scheduled, render, List.of());
    }

    public RunConfig {
        scheduled = scheduled != null && scheduled;
        productIds = productIds == null ? List.of() : productIds;
        settleSeconds = settleSeconds == null ? 60 : settleSeconds;
        orderIdVar = orderIdVar == null || orderIdVar.isBlank() ? "orderId" : orderIdVar.strip();
        diskIds = diskIds == null ? List.of() : diskIds;
        watchIds = watchIds == null ? List.of() : watchIds;
        baselineSeconds = baselineSeconds == null ? 30 : baselineSeconds;
        // 以前の条件は lag に1つだけ持っていた。読み込んだら lags にそろえる
        lags = lags != null && !lags.isEmpty() ? lags : lag != null ? List.of(lag) : List.of();
        lags = lags.stream().filter(l -> l != null && l.url() != null && !l.url().isBlank()).toList();
        lag = null;
        mode = mode == null ? "normal" : mode;
        // 限界の測定では画面の描画を測らない（保存した条件や定期実行に残っていても）
        render = render != null && render && !"limit".equals(mode);
        percentile = percentile == null ? 95 : percentile;
        // 0 は完了時間の指定なし
        maxSeconds = maxSeconds == null ? 0 : maxSeconds;
        // 空なら scenarioId の1本だけ
        mix = mix == null ? List.of() : mix;
        // 指定がなければ、シンキング時間を入れる
        thinking = thinking == null || thinking;
        precision = precision == null ? 5 : precision;
        repeats = repeats == null ? 3 : repeats;
        cooldownSeconds = cooldownSeconds == null ? 10 : cooldownSeconds;
        soakSeconds = soakSeconds == null ? 0 : soakSeconds;
        targetIds = targetIds == null ? List.of() : targetIds;
    }
}
