package io.quarkusdroneshop.gangi.infrastructure.web;

import io.quarkusdroneshop.gangi.domain.report.Report;

/** レポートの一覧に出す項目。 */
public record ReportSummary(String id, String scenarioName, String startedAt, boolean passed,
        int comfortableUsers, String title, String baseUrl, boolean scheduled) {
    public static ReportSummary of(Report r) {
        return new ReportSummary(r.id(), r.scenarioName(), r.startedAt(), r.passed(), r.comfortableUsers(),
                r.title(), r.baseUrl(), r.config().scheduled());
    }
}
