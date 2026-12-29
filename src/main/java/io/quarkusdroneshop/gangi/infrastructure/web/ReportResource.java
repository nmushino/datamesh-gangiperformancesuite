package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.report.History;
import io.quarkusdroneshop.gangi.domain.report.Report;
import io.quarkusdroneshop.gangi.infrastructure.external.Catalog;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.interchange.Exporter;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import io.smallrye.common.annotation.Blocking;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** レポートの参照、改名、削除、書き出し、カタログ反映。 */
@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ReportResource {
    @Inject
    Store store;

    @Inject
    TargetGuard guard;

    @Inject
    tools.jackson.databind.ObjectMapper mapper;

    @Inject
    ReportLibrary library;

    public record ReportSummary(String id, String scenarioName, String startedAt, boolean passed,
            int comfortableUsers, String title, String baseUrl, boolean scheduled) {
        public static ReportSummary of(Report r) {
            return new ReportSummary(r.id(), r.scenarioName(), r.startedAt(), r.passed(), r.comfortableUsers(),
                    r.title(), r.baseUrl(), r.config().scheduled());
        }
    }

    public record Title(String title) {
    }

    @PUT
    @Path("/reports/{id}/title")
    public Report rename(@PathParam("id") String id, Title request) {
        var title = request.title() == null ? "" : request.title().strip();
        if (title.length() > 100) {
            throw new IllegalArgumentException("レポート名は100文字までです");
        }
        var renamed = library.find(id).withTitle(title);
        store.put("reports", ReportLibrary.key(renamed), renamed);
        return renamed;
    }

    @DELETE
    @Path("/reports/{id}")
    public void deleteReport(@PathParam("id") String id) {
        store.delete("reports", ReportLibrary.key(library.find(id)));
        store.delete("aireviews", id);
    }

    /** 過去の似たレポートと、条件が同じ回から見た傾向。 */
    @GET
    @Path("/reports/{id}/history")
    public History.Result history(@PathParam("id") String id) {
        return History.of(library.find(id), store.list("reports", Report.class));
    }

    @GET
    @Path("/reports")
    public List<ReportSummary> reports() {
        return store.list("reports", Report.class).stream()
                .sorted(Comparator.comparing(Report::startedAt).reversed())
                .map(ReportSummary::of)
                .toList();
    }

    @GET
    @Path("/reports/{id}")
    public Report report(@PathParam("id") String id) {
        return library.find(id);
    }

    @GET
    @Path("/reports/{id}/baselines")
    public List<ReportSummary> baselines(@PathParam("id") String id) {
        return library.earlier(library.find(id)).stream()
                .map(ReportSummary::of)
                .toList();
    }

    public record CatalogRequest(String url, boolean send) {
    }

    /** send が false なら、書く内容を返すだけで何も送らない。 */
    @POST
    @Path("/reports/{id}/catalog")
    public List<Catalog.Entry> catalog(@PathParam("id") String id, CatalogRequest request)
            throws InterruptedException {
        var report = library.find(id);
        if (report.products().isEmpty()) {
            throw new IllegalArgumentException("このレポートには、データプロダクトの結果がありません");
        }
        return Catalog.publish(report, guard.checkBase(request.url()), request.send());
    }

    @GET
    @Path("/reports/{id}/export")
    @Produces(MediaType.WILDCARD)
    public Response export(@PathParam("id") String id, @QueryParam("format") String format) {
        var r = library.find(id);
        var type = format == null ? "html" : format;
        var body = switch (type) {
            case "csv" -> Exporter.csv(r);
            case "junit" -> Exporter.junit(r);
            case "html" -> Exporter.html(r, mapper.writeValueAsString(r),
                    mapper.writeValueAsString(library.earlier(r).stream().findFirst().orElse(null)),
                    library.features().dataMesh());
            default -> throw new IllegalArgumentException("format は csv / html / junit です");
        };
        var ext = type.equals("junit") ? "xml" : type;
        var mime = Map.of("csv", "text/csv", "junit", "application/xml", "html", "text/html").get(type);
        return Response.ok(body).type(mime + ";charset=UTF-8")
                .header("Content-Disposition", "attachment; filename=\"gangi-" + r.id() + "." + ext + "\"").build();
    }
}
