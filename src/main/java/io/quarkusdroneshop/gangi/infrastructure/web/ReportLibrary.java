package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.Comparator;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.report.Report;
import io.quarkusdroneshop.gangi.domain.settings.Features;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;

/** レポートと機能の設定の読み出し。複数の API で使う。 */
@ApplicationScoped
public class ReportLibrary {
    @Inject
    Store store;

    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "gangi.max-users")
    int defaultMaxUsers;

    public Report find(String id) {
        return store.list("reports", Report.class).stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(NotFoundException::new);
    }

    /** 同じ条件で、これより前に実行したレポート。新しい順。 */
    public List<Report> earlier(Report current) {
        return store.list("reports", Report.class).stream()
                .filter(r -> r.startedAt().compareTo(current.startedAt()) < 0
                        && r.config().scenarioId().equals(current.config().scenarioId())
                        && r.config().mode().equals(current.config().mode())
                        && r.config().mix().equals(current.config().mix())
                        && r.config().thinking().equals(current.config().thinking())
                        && r.baseUrl().equals(current.baseUrl()))
                .sorted(Comparator.comparing(Report::startedAt).reversed())
                .toList();
    }

    /** 保存名。実行時（RunService）と同じ作り方にする。 */
    public static String key(Report r) {
        return r.startedAt().replaceAll("[^0-9]", "").substring(0, 14) + "-" + r.id();
    }

    /** 保存した設定に、今効いている上限を入れて返す。 */
    public Features features() {
        var saved = store.list("features", Features.class).stream().findFirst()
                .orElse(new Features(true, null, null, null));
        // 画面には、今効いている上限を返す
        return new Features(saved.dataMesh(), saved.missPercent(), saved.renderGapMillis(),
                saved.maxUsers() == null ? defaultMaxUsers : saved.maxUsers());
    }
}
