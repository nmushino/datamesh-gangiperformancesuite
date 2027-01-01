package io.quarkusdroneshop.gangi.infrastructure.run;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import io.quarkus.runtime.StartupEvent;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.report.Report;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

/** 決めた曜日と時刻に、保存した条件で試験を始める。アプリが止まっていた時間の分は実行しない。 */
@ApplicationScoped
public class Schedules {
    private static final Logger LOG = Logger.getLogger(Schedules.class);
    private static final String KIND = "schedules";
    /** 指定の時刻からこの時間内に確認できれば実行する。 */
    private static final Duration WINDOW = Duration.ofMinutes(5);

    @Inject
    Store store;

    @Inject
    RunService runs;

    private ScheduledExecutorService timer;

    /** days は 1（月）〜7（日）、time は HH:mm。lastDate は最後に時刻が来た日。 */
    public record Schedule(String id, boolean enabled, List<Integer> days, String time, String zone,
            RunConfig config, String scenarioName, String lastDate, String lastRunId, String lastMessage) {
    }

    void start(@Observes StartupEvent event) {
        timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("schedules").factory());
        timer.scheduleWithFixedDelay(() -> {
            try {
                tick(Instant.now());
            } catch (RuntimeException e) {
                // 例外で定期実行そのものが止まらないようにする
                LOG.error("定期実行の確認に失敗しました", e);
            }
        }, 10, 20, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (timer != null) {
            timer.shutdownNow();
        }
    }

    public List<Schedule> all() {
        return store.list(KIND, Schedule.class);
    }

    public synchronized Schedule create(Report base, List<Integer> days, String time, String zone,
            boolean consent) {
        if (!consent) {
            throw new IllegalArgumentException("自動で実行されること、対象を試験してよいことを確認してください");
        }
        if (days == null || days.isEmpty() || days.stream().anyMatch(d -> d == null || d < 1 || d > 7)) {
            throw new IllegalArgumentException("曜日を選んでください");
        }
        try {
            if (time == null || !time.matches("\\d{2}:\\d{2}")) {
                throw new IllegalArgumentException("時刻は HH:mm の形です");
            }
            LocalTime.parse(time);
            ZoneId.of(zone == null ? "" : zone);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("時刻かタイムゾーンが正しくありません");
        }
        var schedule = new Schedule(UUID.randomUUID().toString(), true, days.stream().distinct().sorted().toList(),
                time, zone, base.config(), base.scenarioName(), null, null, null);
        store.put(KIND, schedule.id(), schedule);
        return schedule;
    }

    public synchronized void enable(String id, boolean enabled) {
        var s = store.get(KIND, id, Schedule.class);
        store.put(KIND, id, new Schedule(s.id(), enabled, s.days(), s.time(), s.zone(), s.config(), s.scenarioName(),
                s.lastDate(), s.lastRunId(), s.lastMessage()));
    }

    public synchronized void delete(String id) {
        store.delete(KIND, id);
    }

    /** 初期化。クラスタと AI の接続先（設定）は残す。定期実行は、消すシナリオとレポートが元なので一緒に消す。 */
    public synchronized void reset() {
        // ロックの順は tick と同じ（定期実行 → テスト実行）
        runs.whileIdle(() -> List.of(KIND, "hosts", "scenarios", "candidates", "actions",
                "targets", "disks", "products",
                "reports", "aireviews").forEach(store::clear));
    }

    public synchronized void tick(Instant now) {
        for (var s : all()) {
            var local = ZonedDateTime.ofInstant(now, ZoneId.of(s.zone()));
            var today = local.toLocalDate().toString();
            var late = Duration.between(LocalTime.parse(s.time()), local.toLocalTime());
            if (!s.enabled() || !s.days().contains(local.getDayOfWeek().getValue()) || today.equals(s.lastDate())
                    || late.isNegative() || late.compareTo(WINDOW) > 0) {
                continue;
            }
            String runId = s.lastRunId();
            String message;
            try {
                runId = runs.start(s.config().startedBySchedule(true)).status().id();
                message = "開始しました";
            } catch (RuntimeException e) {
                message = "開始できませんでした: "
                        + (e instanceof jakarta.ws.rs.NotFoundException ? "シナリオか監視対象が削除されています" : e.getMessage());
            }
            LOG.infof("schedule %s: %s", s.id(), message);
            store.put(KIND, s.id(), new Schedule(s.id(), true, s.days(), s.time(), s.zone(), s.config(),
                    s.scenarioName(), today, runId, local.toLocalDateTime().withNano(0) + " " + message));
        }
    }
}
