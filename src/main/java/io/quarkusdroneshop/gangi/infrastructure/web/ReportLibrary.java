package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.Comparator;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.report.Report;
import io.quarkusdroneshop.gangi.domain.settings.Features;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** レポートと機能の設定の読み出し。複数の API で使う。 */
@ApplicationScoped
public class ReportLibrary {
    @Inject
    Store store;

    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "gangi.max-users")
    int defaultMaxUsers;

    public Report find(String id) {
        return store.find("reports", id, Report.class, r -> r.id().equals(id));
    }

    /** 同じ条件で、これより前に実行したレポート。新しい順。 */
    public List<ReportSummary> earlier(Report current) {
        return store.collect("reports", Report.class, r -> comparable(current, r) ? ReportSummary.of(r) : null)
                .stream()
                .sorted(Comparator.comparing(ReportSummary::startedAt).reversed())
                .toList();
    }

    /** 同じ条件の、直前の回。無ければ null。 */
    public Report previous(Report current) {
        return earlier(current).stream().findFirst().map(r -> find(r.id())).orElse(null);
    }

    private static boolean comparable(Report current, Report r) {
        return r.startedAt().compareTo(current.startedAt()) < 0
                && r.config().scenarioId().equals(current.config().scenarioId())
                && r.config().mode().equals(current.config().mode())
                && r.config().mix().equals(current.config().mix())
                && r.config().thinking().equals(current.config().thinking())
                && r.baseUrl().equals(current.baseUrl());
    }

    /** 保存名。実行時（RunService）と同じ作り方にする。 */
    public static String key(Report r) {
        return r.startedAt().replaceAll("[^0-9]", "").substring(0, 14) + "-" + r.id();
    }

    /** 保存した設定に、今効いている上限を入れて返す。 */
    public Features features() {
        var saved = store.list("features", Features.class).stream().findFirst()
                .orElse(new Features(true, null, null, null, null, null, null, null, null, null,
                        null, null, null, null, null));
        // 画面には、今効いている上限を返す
        return new Features(saved.dataMesh(), saved.missPercent(), saved.renderGapMillis(),
                saved.maxUsers() == null ? defaultMaxUsers : saved.maxUsers(), saved.bouncePercent(),
                saved.visitorsPerHour(), saved.buyPercent(), saved.orderAmount(),
                saved.lossEstimate(), saved.midIncreases(),
                saved.allLeaveSeconds(), saved.lossTarget(), saved.operationsPerHour(), saved.hourlyCost(),
                saved.baseSeconds());
    }
}
