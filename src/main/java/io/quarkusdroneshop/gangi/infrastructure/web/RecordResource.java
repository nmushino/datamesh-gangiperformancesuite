package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.scenario.Csv;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.domain.scenario.ScreenActions;
import io.quarkusdroneshop.gangi.infrastructure.external.Recorder;
import io.quarkusdroneshop.gangi.infrastructure.http.Preview;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 画面を操作して、その通信をシナリオにする。 */
@Path("/api/record")
@Produces(MediaType.APPLICATION_JSON)
public class RecordResource {
    @Inject
    Recorder recorder;

    @Inject
    TargetGuard guard;

    @Inject
    ScenarioResource api;

    @Inject
    ObjectMapper mapper;

    @Inject
    Store store;

    public record StartRequest(String name, String url, Boolean skipStatic, Boolean mask, Boolean detectCsrf) {
    }

    /** 記録中の設定。終了時の取り込みに使う。 */
    private volatile StartRequest current;

    /** 直前の再生が、画面の操作の再現かどうか。 */
    private volatile boolean replayedActions;

    private ScreenActions actions(String id) {
        try {
            return store.get("actions", id, ScreenActions.class);
        } catch (jakarta.ws.rs.NotFoundException e) {
            return new ScreenActions(List.of());
        }
    }

    @GET
    public Map<String, Object> status() {
        var result = new LinkedHashMap<String, Object>();
        try {
            var status = mapper.readTree(recorder.get("/status").body());
            boolean recording = status.path("recording").asBoolean(false);
            result.put("available", true);
            result.put("recording", recording);
            result.put("url", status.path("url").asString(""));
            result.put("name", recording && current != null ? current.name() : "");
            result.put("replay", status.path("replay"));
        } catch (Recorder.Unavailable e) {
            result.put("available", false);
            result.put("recording", false);
        }
        return result;
    }

    @POST
    @Path("/start")
    @Consumes(MediaType.APPLICATION_JSON)
    public synchronized void start(StartRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("シナリオ名を入れてください");
        }
        var url = guard.checkBase(request.url()).toString();
        recorder.post("/start", Map.of("url", url, "allowedHosts", guard.allowed()));
        current = request;
    }

    public record ReplayRequest(String scenarioId, int row) {
    }

    /** 登録したシナリオを、CSV の1行を使って画面のあるブラウザで1回動かす。 */
    @POST
    @Path("/replay")
    @Consumes(MediaType.APPLICATION_JSON)
    public synchronized void replay(ReplayRequest request) {
        var s = store.get("scenarios", request.scenarioId(), Scenario.class);
        var url = guard.checkBase(s.baseUrl()).toString();
        var rows = Csv.parse(s.csv());
        var vars = Preview.vars(rows, request.row());
        var actions = actions(s.id());
        // 画面の操作を記録したシナリオは操作を、それ以外は通信を再現する
        if (actions.items().isEmpty()) {
            recorder.post("/start",
                    Map.of("url", url, "allowedHosts", guard.allowed(), "steps", Preview.replay(s, vars)));
        } else {
            recorder.post("/start", Map.of("url", url, "allowedHosts", guard.allowed(),
                    "actions", actions.filled(rows.isEmpty() ? Map.of() : rows.get(0), vars)));
        }
        replayedActions = !actions.items().isEmpty();
    }

    @GET
    @Path("/replay")
    public Map<String, Object> replayResult() {
        var result = mapper.readTree(recorder.get("/result").body());
        var steps = new ArrayList<Preview.StepView>();
        result.path("steps").forEach(n -> steps.add(Preview.replayed(n)));
        return Map.of("done", result.path("done").asBoolean(false), "steps", steps, "actions", replayedActions);
    }

    @POST
    @Path("/ticket")
    public Map<String, String> ticket() {
        return Map.of("ticket", recorder.newTicket());
    }

    @POST
    @Path("/finish")
    public synchronized ScenarioResource.ImportResult finish() {
        JsonNode har = mapper.readTree(recorder.post("/stop", Map.of()));
        var options = current;
        current = null;
        var name = options == null ? "記録したシナリオ" : options.name().strip();
        var imported = api.importHar(new ScenarioResource.ImportRequest(name, har,
                options == null || !Boolean.FALSE.equals(options.skipStatic()),
                options == null || !Boolean.FALSE.equals(options.mask()),
                options == null || !Boolean.FALSE.equals(options.detectCsrf())));
        var actions = har.path("log").path("_actions");
        if (actions.isArray() && !actions.isEmpty()) {
            store.put("actions", imported.scenario().id(),
                    new ScreenActions(List.of(mapper.treeToValue(actions, ScreenActions.Action[].class))));
        }
        return imported;
    }

    @POST
    @Path("/cancel")
    public synchronized void cancel() {
        recorder.post("/cancel", Map.of());
        current = null;
    }

    /** 画面表示用の noVNC (記録用コンテナに入っているもの) を中継する。 */
    @GET
    @Path("/novnc/{file: [A-Za-z0-9_\\-/]+\\.js}")
    @Produces("text/javascript")
    public Response novnc(@PathParam("file") String file) {
        var response = recorder.get("/novnc/" + file);
        return Response.status(response.statusCode()).entity(response.body()).build();
    }
}
