package io.quarkusdroneshop.gangi.domain.monitoring;

/** 画面の表示にかかった時間（ミリ秒）。値は中央値。合否には使わない。 */
public record RenderStep(Integer step, String name, long samples, double responseMs, Double fcpMs, double displayMs,
        Double p90DisplayMs, double p95DisplayMs, double scriptMs, double layoutMs) {
}
