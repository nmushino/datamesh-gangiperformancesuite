package io.quarkusdroneshop.gangi.infrastructure.web;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.scenario.Choices;
import io.quarkusdroneshop.gangi.domain.scenario.Correlator;
import io.quarkusdroneshop.gangi.domain.scenario.Csv;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.domain.scenario.ScenarioMerge;
import io.quarkusdroneshop.gangi.infrastructure.http.ArrivalTracker;
import io.quarkusdroneshop.gangi.infrastructure.http.Preview;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.interchange.HarImporter;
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
import jakarta.ws.rs.core.MediaType;
import tools.jackson.databind.JsonNode;

/** シナリオの登録、取り込み、結合、プレビュー、試し実行。 */
@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ScenarioResource {
    @Inject
    Store store;

    @Inject
    TargetGuard guard;

    public record ImportRequest(String name, JsonNode har, boolean skipStatic, boolean mask, boolean detectCsrf) {
    }

    public record ImportResult(Scenario scenario, int skipped, List<String> warnings) {
    }

    public record Trial(String step, boolean ok, double ms, String error) {
    }

    @GET
    @Path("/scenarios")
    public List<Scenario> scenarios() {
        return store.list("scenarios", Scenario.class).stream()
                .sorted(Comparator.comparing(Scenario::updatedAt).reversed()).toList();
    }

    @POST
    @Path("/scenarios")
    public Scenario create(Scenario s) {
        return save(UUID.randomUUID().toString(), s);
    }

    @PUT
    @Path("/scenarios/{id}")
    public Scenario update(@PathParam("id") String id, Scenario s) {
        store.get("scenarios", id, Scenario.class);
        return save(id, s);
    }

    @DELETE
    @Path("/scenarios/{id}")
    public void delete(@PathParam("id") String id) {
        store.delete("scenarios", id);
        store.delete("candidates", id);
        store.delete("actions", id);
    }

    @POST
    @Path("/scenarios/import")
    public ImportResult importHar(ImportRequest request) {
        if (request.har() == null) {
            throw new IllegalArgumentException("HAR ファイルを指定してください");
        }
        var imported = HarImporter.parse(request.har(), request.skipStatic(), request.mask(), request.detectCsrf(),
                guard::permits);
        var scenario = save(UUID.randomUUID().toString(), new Scenario(null, request.name(), imported.baseUrl(),
                imported.steps(), imported.passwords().isEmpty() ? "" : String.join(",", imported.passwords()) + "\n",
                null));
        store.put("candidates", scenario.id(), new Candidates(imported.candidates()));
        var warnings = new ArrayList<>(imported.warnings());
        if (!imported.candidates().isEmpty()) {
            warnings.add("引き継ぎの候補が " + imported.candidates().size() + " 件あります。下の「引き継ぎの候補」を確認してください");
        }
        try {
            guard.checkBase(imported.baseUrl());
        } catch (IllegalArgumentException e) {
            warnings.add(e.getMessage());
        }
        return new ImportResult(scenario, imported.skipped(), warnings);
    }

    public record Candidates(List<Correlator.Candidate> items) {
    }

    public record MergeRequest(String first, String second, String name) {
    }

    /** first の後ろに second のステップをつないだシナリオを、新しく登録する。元の2つは残す。 */
    @POST
    @Path("/scenarios/merge")
    public Scenario merge(MergeRequest request) {
        var first = store.get("scenarios", request.first(), Scenario.class);
        var second = store.get("scenarios", request.second(), Scenario.class);
        return save(UUID.randomUUID().toString(), ScenarioMerge.merge(first, second, request.name()));
    }

    @GET
    @Path("/scenarios/{id}/candidates")
    public List<Correlator.Candidate> candidates(@PathParam("id") String id) {
        try {
            return store.get("candidates", id, Candidates.class).items();
        } catch (jakarta.ws.rs.NotFoundException e) {
            return List.of();
        }
    }

    /** awaitStep は、応答が成功するまで待つステップ（0 始まり）。データが後から届く問い合わせに使う。 */
    public record PreviewRequest(int row, boolean send, Integer awaitStep) {
    }

    /** CSV の行を選んで、送る内容を見る。send なら1人で実際に流す。 */
    @POST
    @Path("/scenarios/{id}/preview")
    public Preview.Result preview(@PathParam("id") String id, PreviewRequest request) throws InterruptedException {
        var s = store.get("scenarios", id, Scenario.class);
        var rows = Csv.parse(s.csv());
        var vars = Preview.vars(rows, request.row());
        var steps = new ArrayList<Preview.StepView>();
        if (!request.send()) {
            s.steps().forEach(step -> steps.add(Preview.dry(s, step, vars)));
        } else {
            try (var http = ScenarioClient.newHttpClient()) {
                guard.checkStepHosts(s.steps());
                var client = new ScenarioClient(http, guard.checkBase(s.baseUrl()), vars).allow(guard::permits);
                client.capture = true;
                for (var step : s.steps()) {
                    client.last = null;
                    var r = client.execute(step);
                    // 問い合わせ（GET）は繰り返しても注文などが増えないので、届くまで最大10秒待つ
                    boolean await = request.awaitStep() != null && request.awaitStep() == steps.size()
                            && step.method().equals("GET");
                    for (int i = 0; await && i < 10 && r.status() / 100 != 2; i++) {
                        Thread.sleep(1000);
                        r = client.execute(step);
                    }
                    steps.add(Preview.sent(step, client.last, r));
                    if (!r.ok()) {
                        break;
                    }
                }
            }
        }
        return Preview.result(rows, request.row(), request.send(), steps);
    }

    /** 画面のリストボックスの選択肢。画面を開く（GET）ステップだけを流し、送信はしない。 */
    @GET
    @Path("/scenarios/{id}/choices")
    public List<Choices.Field> choices(@PathParam("id") String id) throws InterruptedException {
        var s = store.get("scenarios", id, Scenario.class);
        var vars = new LinkedHashMap<String, String>();
        var rows = Csv.parse(s.csv());
        if (!rows.isEmpty()) {
            vars.putAll(rows.get(0));
        }
        var found = new LinkedHashMap<String, Choices.Field>();
        try (var http = ScenarioClient.newHttpClient()) {
            guard.checkStepHosts(s.steps());
            var client = new ScenarioClient(http, guard.checkBase(s.baseUrl()), vars).allow(guard::permits);
            client.capture = true;
            for (var step : s.steps()) {
                if (!step.method().equals("GET")) {
                    break;
                }
                client.last = null;
                client.execute(step);
                if (client.last != null && client.last.response() != null && client.last.html()) {
                    Choices.parse(client.last.response()).forEach(f -> found.putIfAbsent(f.name(), f));
                }
            }
        }
        return List.copyOf(found.values());
    }

    /** 1人で1回だけ流す。 */
    @POST
    @Path("/scenarios/{id}/try")
    public List<Trial> tryOnce(@PathParam("id") String id) throws InterruptedException {
        var s = store.get("scenarios", id, Scenario.class);
        var vars = new LinkedHashMap<String, String>();
        var rows = Csv.parse(s.csv());
        if (!rows.isEmpty()) {
            vars.putAll(rows.get(0));
        }
        vars.put("vu", "1");
        vars.put("iteration", "1");
        var results = new ArrayList<Trial>();
        try (var http = ScenarioClient.newHttpClient()) {
            guard.checkStepHosts(s.steps());
            var client = new ScenarioClient(http, guard.checkBase(s.baseUrl()), vars).allow(guard::permits);
            guard.checkArrivals(s.steps());
            for (var step : s.steps()) {
                long sent = System.nanoTime();
                var r = client.execute(step);
                results.add(new Trial(step.name(), r.ok(), Stats.round(r.nanos() / 1e6), r.error()));
                if (!r.ok()) {
                    break;
                }
                if (step.arrival() != null) {
                    var name = "到達確認（" + ArrivalTracker.name(step) + "）";
                    try {
                        var check = client.arrivalCheck(step.arrival(), sent);
                        var o = ArrivalTracker.await(http, check);
                        results.add(new Trial(name, o.arrived(),
                                Stats.round((o.arrived() ? o.latencyNanos() : System.nanoTime() - sent) / 1e6),
                                o.error()));
                        if (o.arrived() && check.schema() != null) {
                            var problems = ArrivalTracker.violations(http, check, o.body(), new java.util.HashMap<>());
                            results.add(new Trial("契約の検査（" + ArrivalTracker.name(step) + "）", problems.isEmpty(), 0,
                                    problems.isEmpty() ? null : String.join("、", problems)));
                        }
                    } catch (IllegalArgumentException | IllegalStateException e) {
                        results.add(new Trial(name, false, 0, e.getMessage()));
                    }
                }
            }
        }
        return results;
    }

    private Scenario save(String id, Scenario s) {
        if (s.name() == null || s.name().isBlank()) {
            throw new IllegalArgumentException("シナリオ名を入れてください");
        }
        if (s.steps() == null || s.steps().isEmpty()) {
            throw new IllegalArgumentException("ステップが1件もありません");
        }
        for (var step : s.steps()) {
            if (step.method() == null || !step.method().matches("GET|POST|PUT|PATCH|DELETE|HEAD")
                    || step.path() == null || !step.path().matches("(?i)(/|https?://|\\$\\{).*")) {
                throw new IllegalArgumentException("ステップのメソッドとパス（/ か http(s):// 始まり）を確認してください: " + step.name());
            }
            if (step.extracts() != null) {
                step.extracts().forEach(e -> ScenarioClient.checkExtract(step.name(), e));
            }
        }
        // 登録していないドメインのシナリオは作れない
        guard.checkBase(s.baseUrl());
        guard.checkStepHosts(s.steps());
        guard.checkArrivals(s.steps());
        var saved = new Scenario(id, s.name().strip(), s.baseUrl() == null ? "" : s.baseUrl().strip(), s.steps(),
                s.csv() == null ? "" : s.csv(), Instant.now().toString());
        store.put("scenarios", id, saved);
        return saved;
    }
}
