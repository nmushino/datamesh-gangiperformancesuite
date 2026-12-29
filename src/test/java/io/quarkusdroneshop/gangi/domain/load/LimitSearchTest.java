package io.quarkusdroneshop.gangi.domain.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;

class LimitSearchTest {
    static final List<Integer> LEVELS = List.of(10, 32, 47, 81, 103, 138, 156, 189, 200);

    static LimitSearch.Result search(IntPredicate pass, List<String> log, int repeats, int soak) {
        var s = new LimitSearch();
        s.run(LEVELS, 200, 5, repeats, 1, soak, (phase, users, seconds) -> {
            log.add(phase + ":" + users);
            return pass.test(users);
        });
        return s.result();
    }

    @Test
    void narrowsBetweenTheLastPassAndTheFirstFail() {
        var log = new ArrayList<String>();
        var r = search(u -> u <= 123, log, 3, 0);
        assertTrue(r.limit() > 118 && r.limit() <= 123, "limit " + r.limit());
        assertEquals(3, r.rounds().size());
        assertTrue(r.complete());
        assertFalse(r.reachedMax());
        assertEquals("粗く探す:138", log.get(5));
        assertEquals("絞り込み1回目:120", log.get(6));
    }

    @Test
    void laterRoundsCanLeaveTheFirstRange() {
        var capacity = new int[] { 123 };
        var s = new LimitSearch();
        // 2回目以降は対象が弱くなる
        s.run(LEVELS, 200, 5, 2, 1, 0, (phase, users, seconds) -> {
            if (phase.equals("確認2回目")) {
                capacity[0] = 60;
            }
            return users <= capacity[0];
        });
        assertTrue(s.result().low() <= 60, s.result().toString());
        assertTrue(s.result().high() >= 118, s.result().toString());
    }

    @Test
    void handlesBothEnds() {
        var all = search(u -> true, new ArrayList<>(), 3, 60);
        assertEquals(200, all.limit());
        assertTrue(all.reachedMax());
        assertEquals(Boolean.TRUE, all.soakPassed());
        var none = search(u -> false, new ArrayList<>(), 3, 60);
        assertEquals(0, none.limit());
        assertEquals(null, none.soakPassed());
    }
}
