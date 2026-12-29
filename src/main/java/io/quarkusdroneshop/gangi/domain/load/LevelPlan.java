package io.quarkusdroneshop.gangi.domain.load;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 段ごとの人数。同じ seed なら同じ並びになる（画面のプレビューと実行で共通）。 */
public final class LevelPlan {
    private LevelPlan() {
    }

    public static List<Integer> levels(int start, int max, int minInc, int maxInc, long seed) {
        if (start < 1 || max < start || minInc < 1 || maxInc < minInc) {
            throw new IllegalArgumentException("人数の指定が正しくありません（1 ≦ 開始 ≦ 最大、1 ≦ 増加最小 ≦ 増加最大）");
        }
        var random = new Random(seed);
        var levels = new ArrayList<Integer>();
        int users = start;
        levels.add(users);
        while (users < max) {
            users = (int) Math.min(max, users + (long) minInc + random.nextInt(maxInc - minInc + 1));
            levels.add(users);
            if (levels.size() > 400) {
                throw new IllegalArgumentException("負荷レベルが400段階を超えます。1回に増やす人数を大きくしてください");
            }
        }
        return levels;
    }
}
