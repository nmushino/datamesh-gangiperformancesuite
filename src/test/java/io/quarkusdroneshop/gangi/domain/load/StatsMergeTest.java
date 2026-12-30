package io.quarkusdroneshop.gangi.domain.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 負荷エージェントごとの集計を足しても、1か所で集めた場合と同じになること。 */
class StatsMergeTest {

    @Test
    void 分けて集めて足すと1か所で集めた値と同じになる() {
        var one = new Stats();
        var parts = new Stats[] { new Stats(), new Stats() };
        for (int i = 1; i <= 1000; i++) {
            // 片方に遅い応答が偏っても、p95 は全体の分布から出る
            parts[i <= 900 ? 0 : 1].add(i * 1_000_000L, i % 100 != 0);
            one.add(i * 1_000_000L, i % 100 != 0);
        }
        var merged = new Stats();
        for (var part : parts) {
            merged.merge(part.drain());
            assertNull(part.drain());
        }
        assertEquals(one.summary("全体", 10), merged.summary("全体", 10));
    }
}
