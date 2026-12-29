package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;

/** 相手への接続時間。人数が最も少ないときと多いときを比べる。noResponse は応答が無かったリクエスト数。 */
public record Network(List<String> targets, int lowUsers, Double lowMs, int highUsers, Double highMs, long probes,
        long failures, long noResponse, boolean changed, boolean slow, List<TrendPoint> points) {
}
