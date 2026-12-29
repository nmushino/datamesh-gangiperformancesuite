package io.quarkusdroneshop.gangi.domain.load;

import java.util.ArrayList;
import java.util.List;

/**
 * 限界の探し方。粗く上げて超過した所で、手前との間を半分ずつ絞る。
 * 2回目以降は前回の結果から刻み幅ずつ上下して測り直す（最初の範囲の外へもずれられる）。
 */
public final class LimitSearch {
    /** その人数が目標内なら true。 */
    @FunctionalInterface
    public interface Probe {
        boolean pass(String phase, int users, int seconds);
    }

    /**
     * limit は各回の中央値、low〜high は幅。reachedMax は最大人数でも超過しなかったこと。
     * complete は予定の回数を測り終えたこと。
     */
    public record Result(int limit, int low, int high, List<Integer> rounds, boolean reachedMax, Boolean soakPassed,
            boolean complete) {
    }

    private final List<Integer> rounds = new ArrayList<>();
    private volatile boolean reachedMax;
    private Boolean soakPassed;
    private volatile boolean complete;
    private volatile String note = "";
    private volatile int probesAhead;
    private volatile boolean soakAhead;

    /** 途中で止まっても、そこまでの結果を返せる。 */
    public Result result() {
        if (rounds.isEmpty()) {
            return new Result(0, 0, 0, List.of(), false, soakPassed, false);
        }
        var sorted = rounds.stream().sorted().toList();
        return new Result(sorted.get((sorted.size() - 1) / 2), sorted.getFirst(), sorted.getLast(),
                List.copyOf(rounds), reachedMax, soakPassed, complete);
    }

    public String note() {
        return note;
    }

    /** いまの測定のあとに残っていると見込む回数。完了の目安に使う。 */
    public int probesAhead() {
        return probesAhead;
    }

    public boolean soakAhead() {
        return soakAhead;
    }

    /** 絞り込みに必要な回数。 */
    private static int halvings(int gap, int precision) {
        int count = 0;
        for (; gap > precision; gap = (gap + 1) / 2) {
            count++;
        }
        return count;
    }

    public void run(List<Integer> levels, int maxUsers, int precision, int repeats, int stepSeconds, int soakSeconds,
            Probe probe) {
        int low = 0;
        int high = 0;
        soakAhead = soakSeconds > 0;
        // 2回目以降の測り直しは、1回あたり3回ほどの測定になる
        int again = 3 * Math.max(0, repeats - 1);
        for (int i = 0; i < levels.size(); i++) {
            int users = levels.get(i);
            int gap = i == 0 ? users : users - levels.get(i - 1);
            probesAhead = levels.size() - i - 1 + halvings(gap, precision) + again;
            if (probe.pass("粗く探す", users, stepSeconds)) {
                low = users;
                note = users + "人は目標内";
            } else {
                high = users;
                break;
            }
        }
        if (high == 0) {
            // 最大まで目標内。絞り込む範囲が無い
            rounds.add(low);
            reachedMax = true;
            complete = true;
        } else {
            while (high - low > precision) {
                int middle = (low + high) / 2;
                note = low + "人は目標内、" + high + "人は超過";
                probesAhead = halvings(high - low, precision) - 1 + again;
                if (probe.pass("絞り込み1回目", middle, stepSeconds)) {
                    low = middle;
                } else {
                    high = middle;
                }
            }
            rounds.add(low);
            for (int round = 2; round <= repeats; round++) {
                probesAhead = 3 * (repeats - round + 1) - 1;
                rounds.add(measureAgain(round, rounds.getLast(), maxUsers, precision, stepSeconds, probe));
            }
            complete = true;
        }
        probesAhead = 0;
        soakAhead = false;
        if (soakSeconds > 0 && result().limit() > 0) {
            note = result().limit() + "人をかけ続けて確認しています";
            soakPassed = probe.pass("持続確認", result().limit(), soakSeconds);
        }
    }

    private int measureAgain(int round, int previous, int maxUsers, int precision, int seconds, Probe probe) {
        var phase = "確認" + round + "回目";
        int users = Math.max(1, previous);
        note = "前回は " + previous + "人";
        if (probe.pass(phase, users, seconds)) {
            while (users < maxUsers) {
                int next = Math.min(maxUsers, users + precision);
                if (!probe.pass(phase, next, seconds)) {
                    return users;
                }
                users = next;
            }
            return users;
        }
        while (users > precision) {
            users -= precision;
            if (probe.pass(phase, users, seconds)) {
                return users;
            }
        }
        return 0;
    }
}
