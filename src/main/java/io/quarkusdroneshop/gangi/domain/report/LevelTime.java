package io.quarkusdroneshop.gangi.domain.report;

import java.util.List;

/** 機会損失の試算に使う、負荷レベル1つ分の時間（秒）。display は、画面の表示時間を使ったか。 */
record LevelTime(int users, String phase, double seconds, boolean display) {
    static List<LevelTime> of(Report report) {
        // 1件も返っていないレベルは、時間が分からない
        return report.stages().stream()
                .filter(s -> s.requests() > 0 && (s.unanswered() == null || s.unanswered() < s.requests()))
                .map(s -> {
                    boolean display = Boolean.TRUE.equals(s.displayJudged()) && s.displayMs() != null;
                    return new LevelTime(s.users(), s.phase(), (display ? s.displayMs() : s.avgMs()) / 1000, display);
                }).toList();
    }
}
