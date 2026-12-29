package io.quarkusdroneshop.gangi;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.quarkus.security.identity.SecurityIdentity;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;


import tools.jackson.databind.JsonNode;

import io.smallrye.common.annotation.Blocking;

@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ApiResource {
    @Inject
    SecurityIdentity identity;

    @Inject
    Store store;

    @Inject
    RunService runs;

    @Inject
    TargetGuard guard;

    @Inject
    KubeClient kube;

    @Inject
    ClusterRegistry registry;

    @Inject
    tools.jackson.databind.ObjectMapper mapper;

    @Inject
    Schedules schedules;

    public record ImportRequest(String name, JsonNode har, boolean skipStatic, boolean mask, boolean detectCsrf) {
    }

    public record ImportResult(Model.Scenario scenario, int skipped, List<String> warnings) {
    }

    public record Trial(String step, boolean ok, double ms, String error) {
    }

    @GET
    @Path("/settings")
    public Map<String, Object> settings() {
        return Map.of("allowedHosts", guard.allowed());
    }

    public record ResetRequest(boolean confirm) {
    }

    /** 設定以外の登録と結果をすべて消す。元に戻せない。 */
    @POST
    @Path("/reset")
    public void reset(ResetRequest request) {
        if (request == null || !request.confirm()) {
            throw new IllegalArgumentException("元に戻せないことを確認してから、初期化してください");
        }
        schedules.reset();
    }

    public record HostRequest(String host, String note, boolean consent) {
    }

    @GET
    @Path("/hosts")
    public List<TargetGuard.Entry> hosts() {
        return guard.entries();
    }

    @POST
    @Path("/hosts")
    public TargetGuard.Host addHost(HostRequest request) {
        return guard.add(request.host(), request.note(), request.consent());
    }

    @jakarta.ws.rs.DELETE
    @Path("/hosts/{host}")
    public void removeHost(@jakarta.ws.rs.PathParam("host") String host) {
        guard.remove(host);
    }

    @GET
    @Path("/clusters")
    public List<String> clusters() {
        return kube.clusters();
    }

    public record ClusterRequest(String url, String token, String ca) {
    }

    public record NamespaceRequest(String namespace) {
    }

    @GET
    @Path("/clusters/registered")
    public List<ClusterRegistry.Info> registeredClusters() {
        return registry.infos();
    }

    @PUT
    @Path("/clusters/{name}")
    public void saveCluster(@PathParam("name") String name, ClusterRequest c) {
        if (name.equals(KubeClient.LOCAL) || kube.fileClusters().contains(name)) {
            throw new IllegalArgumentException("この名前は使えません: " + name);
        }
        registry.save(name, c.url(), c.token(), c.ca());
    }

    @DELETE
    @Path("/clusters/{name}")
    public void deleteCluster(@PathParam("name") String name) {
        if (targets().stream().anyMatch(t -> t.cluster().equals(name))) {
            throw new IllegalStateException("このクラスタの監視対象があります。先に「監視Pod」で削除してください");
        }
        registry.delete(name);
    }

    @POST
    @Path("/clusters/{name}/check")
    public Map<String, Integer> checkCluster(@PathParam("name") String name, NamespaceRequest r)
            throws InterruptedException {
        try {
            return Map.of("pods", kube.countPods(name, r.namespace()));
        } catch (IOException e) {
            throw new IllegalArgumentException(e.getMessage() == null ? "クラスタに接続できません" : e.getMessage());
        }
    }

    @GET
    @Path("/targets")
    public List<Monitoring.Target> targets() {
        return store.list("targets", Monitoring.Target.class).stream()
                .sorted(Comparator.comparing(Monitoring.Target::namespace).thenComparing(Monitoring.Target::name))
                .toList();
    }

    /** 接続を確認し、見つかった Pod と現在の値を返す。 */
    @POST
    @Path("/targets/check")
    public List<Monitoring.Pod> check(Monitoring.Target t) throws InterruptedException {
        try {
            return kube.pods(t);
        } catch (IOException e) {
            throw new IllegalArgumentException(e.getMessage() == null ? "クラスタに接続できません" : e.getMessage());
        }
    }

    @POST
    @Path("/targets")
    public Monitoring.Target register(Monitoring.Target t) {
        KubeClient.validate(t);
        if (!kube.clusters().contains(t.cluster())) {
            throw new IllegalArgumentException("登録されていないクラスタです: " + t.cluster());
        }
        var saved = new Monitoring.Target(UUID.randomUUID().toString(), t.cluster(), t.namespace(), t.kind(),
                t.name().strip(), t.role(), t.metricsPort(), t.metricsPath() == null ? "" : t.metricsPath().strip());
        store.put("targets", saved.id(), saved);
        return saved;
    }

    @DELETE
    @Path("/targets/{id}")
    public void unregister(@PathParam("id") String id) {
        store.delete("targets", id);
    }

    @GET
    @Path("/scenarios")
    public List<Model.Scenario> scenarios() {
        return store.list("scenarios", Model.Scenario.class).stream()
                .sorted(Comparator.comparing(Model.Scenario::updatedAt).reversed()).toList();
    }

    @POST
    @Path("/scenarios")
    public Model.Scenario create(Model.Scenario s) {
        return save(UUID.randomUUID().toString(), s);
    }

    @PUT
    @Path("/scenarios/{id}")
    public Model.Scenario update(@PathParam("id") String id, Model.Scenario s) {
        store.get("scenarios", id, Model.Scenario.class);
        return save(id, s);
    }

    @DELETE
    @Path("/scenarios/{id}")
    public void delete(@PathParam("id") String id) {
        store.delete("scenarios", id);
        store.delete("candidates", id);
    }

    @POST
    @Path("/scenarios/import")
    public ImportResult importHar(ImportRequest request) {
        if (request.har() == null) {
            throw new IllegalArgumentException("HAR ファイルを指定してください");
        }
        var imported = HarImporter.parse(request.har(), request.skipStatic(), request.mask(), request.detectCsrf(),
                guard::permits);
        var scenario = save(UUID.randomUUID().toString(), new Model.Scenario(null, request.name(), imported.baseUrl(),
                imported.steps(), imported.passwords().isEmpty() ? "" : String.join(",", imported.passwords()) + "\n", null));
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
    public Model.Scenario merge(MergeRequest request) {
        var first = store.get("scenarios", request.first(), Model.Scenario.class);
        var second = store.get("scenarios", request.second(), Model.Scenario.class);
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
        var s = store.get("scenarios", id, Model.Scenario.class);
        var rows = Csv.parse(s.csv());
        var vars = Preview.vars(rows, request.row());
        var steps = new ArrayList<Preview.Step>();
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
        var s = store.get("scenarios", id, Model.Scenario.class);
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
        var s = store.get("scenarios", id, Model.Scenario.class);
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

    private Model.Scenario save(String id, Model.Scenario s) {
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
        var saved = new Model.Scenario(id, s.name().strip(), s.baseUrl() == null ? "" : s.baseUrl().strip(), s.steps(),
                s.csv() == null ? "" : s.csv(), Instant.now().toString());
        store.put("scenarios", id, saved);
        return saved;
    }

    @GET
    @Path("/plan")
    public List<Integer> plan(@QueryParam("start") int start, @QueryParam("max") int max,
            @QueryParam("min") int min, @QueryParam("inc") int inc, @QueryParam("seed") long seed) {
        return LevelPlan.levels(start, max, min, inc, seed);
    }

    @POST
    @Path("/run")
    public LoadRun.Status start(Model.RunConfig config) {
        // 画面からの実行は、定期実行の印を付けない
        return runs.start(config.startedBySchedule(false)).status();
    }

    @GET
    @Path("/run")
    public Response status() {
        var run = runs.current();
        return run == null ? Response.noContent().build() : Response.ok(run.status()).build();
    }

    public record Control(Integer users, Boolean hold, Boolean stop) {
    }

    @POST
    @Path("/run/control")
    public LoadRun.Status control(Control c) {
        var run = runs.current();
        if (run == null || !run.active()) {
            throw new IllegalStateException("実行中のテストはありません");
        }
        if (Boolean.TRUE.equals(c.stop())) {
            run.stop("手動で停止");
        }
        if ((c.hold() != null || c.users() != null) && run.searching()) {
            throw new IllegalStateException("限界を探している間は、人数を手で変えられません");
        }
        if (c.hold() != null) {
            run.hold(c.hold());
        }
        if (c.users() != null) {
            int max = run.status().maxUsers();
            if (c.users() < 1 || c.users() > max) {
                throw new IllegalArgumentException("人数は1〜" + max + "人で指定してください");
            }
            run.setTarget(c.users());
        }
        return run.status();
    }

    public record ReportSummary(String id, String scenarioName, String startedAt, boolean passed,
            int comfortableUsers, String title, String baseUrl, boolean scheduled) {
        static ReportSummary of(Model.Report r) {
            return new ReportSummary(r.id(), r.scenarioName(), r.startedAt(), r.passed(), r.comfortableUsers(),
                    r.title(), r.baseUrl(), r.config().scheduled());
        }
    }

    public record Title(String title) {
    }

    @PUT
    @Path("/reports/{id}/title")
    public Model.Report rename(@PathParam("id") String id, Title request) {
        var title = request.title() == null ? "" : request.title().strip();
        if (title.length() > 100) {
            throw new IllegalArgumentException("レポート名は100文字までです");
        }
        var renamed = report(id).withTitle(title);
        store.put("reports", reportKey(renamed), renamed);
        return renamed;
    }

    @DELETE
    @Path("/reports/{id}")
    public void deleteReport(@PathParam("id") String id) {
        store.delete("reports", reportKey(report(id)));
        store.delete("aireviews", id);
    }

    /** Keycloak でログインしている利用者。使わない構成では null。 */
    @GET
    @Path("/me")
    public Me me() {
        return new Me(identity.isAnonymous() ? null : identity.getPrincipal().getName());
    }

    public record Me(String user) {
    }

    /** 画面から API キーを登録できるか。手元（Podman）で起動するときだけ有効にする。 */
    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "gangi.ui-secrets", defaultValue = "false")
    boolean uiSecrets;

    /** 設定画面の入力。apiKey は保存だけして、返さない。 */
    public record AiForm(String url, String model, String authorization, String provider, String apiKey) {
        AiReview.Config config() {
            return new AiReview.Config(url, model, authorization, provider);
        }

        String key() {
            return apiKey == null ? "" : apiKey.strip();
        }
    }

    /** 画面で登録した API キー。登録したときの URL と種類にだけ使う。 */
    public record AiKey(String url, String provider, String key) {
        boolean matches(AiReview.Config config) {
            return url.equals(config.url()) && provider.equals(config.provider());
        }
    }

    public record AiView(String url, String model, String authorization, String provider, boolean keySaved,
            boolean canSaveKey) {
    }

    @GET
    @Path("/ai")
    public AiView ai() {
        return view(aiConfig());
    }

    @PUT
    @Path("/ai")
    public AiView saveAi(AiForm form) {
        var config = form.config();
        if (config.url().isEmpty()) {
            store.delete("ai", "default");
            store.delete("aikey", "default");
            return view(config);
        }
        var key = checkedKey(form, config);
        checkAi(config, key);
        store.put("ai", "default", config);
        if (key.isEmpty()) {
            store.delete("aikey", "default");
        } else {
            store.put("aikey", "default", new AiKey(config.url(), config.provider(), key));
        }
        return view(config);
    }

    @POST
    @Path("/ai/check")
    public List<String> checkAiAccess(AiForm form) throws InterruptedException {
        var config = form.config();
        var key = checkedKey(form, config);
        checkAi(config, key);
        try (var http = ScenarioClient.newHttpClient()) {
            return AiReview.models(http, withKey(config, key));
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("AI に接続できません: " + e.getMessage());
        }
    }

    private AiReview.Config aiConfig() {
        return store.list("ai", AiReview.Config.class).stream().findFirst()
                .orElse(new AiReview.Config("", "", "", "openai"));
    }

    private AiView view(AiReview.Config config) {
        return new AiView(config.url(), config.model(), config.authorization(), config.provider(),
                !savedKey(config).isEmpty(), uiSecrets);
    }

    private String savedKey(AiReview.Config config) {
        if (!uiSecrets || !config.authorization().isEmpty()) {
            return "";
        }
        return store.list("aikey", AiKey.class).stream().filter(k -> k.matches(config)).map(AiKey::key).findFirst()
                .orElse("");
    }

    /** 入力されたキーがあればそれを、無ければ同じ接続先に保存してあるキーを使う。 */
    private String checkedKey(AiForm form, AiReview.Config config) {
        var key = form.key();
        if (key.isEmpty()) {
            return savedKey(config);
        }
        if (!uiSecrets) {
            throw new IllegalArgumentException("この環境では、画面から API キーを登録できません");
        }
        if (!config.authorization().isEmpty()) {
            throw new IllegalArgumentException("API キーと認証ヘッダーは、どちらか一方を指定してください");
        }
        // 改行などが混じると、エラーの文にキーが出ることがある
        if (!key.matches("[\\x21-\\x7e]{1,500}")) {
            throw new IllegalArgumentException("API キーに使えない文字があります");
        }
        return key;
    }

    private static AiReview.Config withKey(AiReview.Config config, String key) {
        if (key.isEmpty()) {
            return config;
        }
        return new AiReview.Config(config.url(), config.model(),
                config.provider().equals("claude") ? key : "Bearer " + key, config.provider());
    }

    private void checkAi(AiReview.Config config, String key) {
        if (config.model().isEmpty()) {
            throw new IllegalArgumentException("モデル名を指定してください");
        }
        RunService.requireSecretName(config.authorization());
        if (config.provider().equals("claude") && config.authorization().isEmpty() && key.isEmpty()) {
            throw new IllegalArgumentException("Claude を使うには、API キーを指定してください");
        }
        // AI の接続先は負荷をかける相手ではないので、「ドメイン登録」は求めない
        TargetGuard.checkUrl(config.url());
    }

    /** send が false なら、AI に渡す内容を返すだけで何も送らない。 */
    public record AiRequest(boolean send) {
    }

    public record AiResponse(String input, AiReview.Result review) {
    }

    /** 過去の似たレポートと、条件が同じ回から見た傾向。 */
    @GET
    @Path("/reports/{id}/history")
    public History.Result history(@PathParam("id") String id) {
        return History.of(report(id), store.list("reports", Model.Report.class));
    }

    @GET
    @Path("/reports/{id}/ai")
    public AiResponse aiReview(@PathParam("id") String id) {
        report(id);
        return new AiResponse(null, store.list("aireviews", AiReview.Result.class).isEmpty() ? null : stored(id));
    }

    private AiReview.Result stored(String id) {
        try {
            return store.get("aireviews", id, AiReview.Result.class);
        } catch (NotFoundException e) {
            return null;
        }
    }

    @POST
    @Path("/reports/{id}/ai")
    public AiResponse evaluate(@PathParam("id") String id, AiRequest request) throws InterruptedException {
        var report = report(id);
        var input = AiReview.input(report, earlier(report).stream().findFirst().orElse(null), history(id));
        if (!request.send()) {
            return new AiResponse(input, null);
        }
        var config = aiConfig();
        if (config.url().isEmpty()) {
            throw new IllegalArgumentException("「設定」で AI の接続先を登録してください");
        }
        var key = savedKey(config);
        checkAi(config, key);
        try (var http = ScenarioClient.newHttpClient()) {
            var result = AiReview.ask(http, withKey(config, key), input);
            store.put("aireviews", id, result);
            return new AiResponse(input, result);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("AI の評価に失敗しました: " + e.getMessage());
        }
    }

    /** 保存名。実行時（RunService）と同じ作り方にする。 */
    private static String reportKey(Model.Report r) {
        return r.startedAt().replaceAll("[^0-9]", "").substring(0, 14) + "-" + r.id();
    }

    @GET
    @Path("/reports")
    public List<ReportSummary> reports() {
        return store.list("reports", Model.Report.class).stream()
                .sorted(Comparator.comparing(Model.Report::startedAt).reversed())
                .map(ReportSummary::of)
                .toList();
    }

    @GET
    @Path("/reports/{id}")
    public Model.Report report(@PathParam("id") String id) {
        return store.list("reports", Model.Report.class).stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(NotFoundException::new);
    }

    public record ScheduleRequest(String reportId, List<Integer> days, String time, String zone, boolean consent) {
    }

    public record Enabled(boolean enabled) {
    }

    @GET
    @Path("/schedules")
    public List<Schedules.Schedule> schedules() {
        return schedules.all();
    }

    @POST
    @Path("/schedules")
    public Schedules.Schedule schedule(ScheduleRequest r) {
        return schedules.create(report(r.reportId()), r.days(), r.time(), r.zone(), r.consent());
    }

    @PUT
    @Path("/schedules/{id}/enabled")
    public void enableSchedule(@PathParam("id") String id, Enabled e) {
        schedules.enable(id, e.enabled());
    }

    @DELETE
    @Path("/schedules/{id}")
    public void deleteSchedule(@PathParam("id") String id) {
        schedules.delete(id);
    }

    /** 比べる相手: 同じシナリオ・対象・試験の種類で、これより前に実行したもの（新しい順）。 */
    @GET
    @Path("/disks")
    public List<Model.Disk> disks() {
        return store.list("disks", Model.Disk.class);
    }

    @POST
    @Path("/disks")
    public Model.Disk addDisk(Model.Disk d) {
        checkDisk(d);
        var id = UUID.randomUUID().toString();
        var saved = new Model.Disk(id, d.name().strip(), d.url().strip(), d.namespace().strip(), d.claim(),
                d.authorization(), d.maxUsedPercent());
        store.put("disks", id, saved);
        return saved;
    }

    /** 1回だけ問い合わせて、読める値の件数を返す。 */
    @POST
    @Path("/disks/check")
    public Map<String, Integer> checkDiskAccess(Model.Disk d) throws InterruptedException {
        checkDisk(d);
        var out = new LinkedHashMap<String, Integer>();
        try (var http = ScenarioClient.newHttpClient()) {
            var monitor = new DiskMonitor(http, d);
            for (var q : DiskMonitor.queries(d).entrySet()) {
                out.put(q.getKey(), monitor.query(q.getValue(),
                        q.getKey().equals("usage") ? "persistentvolumeclaim" : "pod").size());
            }
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Prometheus に問い合わせできません: " + e.getMessage());
        }
        return out;
    }

    @DELETE
    @Path("/disks/{id}")
    public void removeDisk(@PathParam("id") String id) {
        store.delete("disks", id);
    }

    private void checkDisk(Model.Disk d) {
        checkDiskFields(d);
        guard.checkBase(d.url().strip());
    }

    static void checkDiskFields(Model.Disk d) {
        if (d.name() == null || d.name().isBlank() || d.url() == null || d.namespace() == null
                || !d.namespace().strip().matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?")
                || !d.claim().matches("[A-Za-z0-9._-]*")) {
            throw new IllegalArgumentException("名前、URL、プロジェクト名（英小文字・数字・-）、PVC名（英数字・. _ -）を確認してください");
        }
        RunService.requireSecretName(d.authorization());
    }

    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "gangi.max-users")
    int defaultMaxUsers;

    @GET
    @Path("/features")
    public Model.Features features() {
        var saved = store.list("features", Model.Features.class).stream().findFirst()
                .orElse(new Model.Features(true, null, null, null));
        // 画面には、今効いている上限を返す
        return new Model.Features(saved.dataMesh(), saved.missPercent(), saved.renderGapMillis(),
                saved.maxUsers() == null ? defaultMaxUsers : saved.maxUsers());
    }

    @PUT
    @Path("/features")
    public void saveFeatures(Model.Features features) {
        if (features.missPercent() < 1 || features.missPercent() > 1000 || features.renderGapMillis() < 1
                || features.renderGapMillis() > 60_000) {
            throw new IllegalArgumentException("超過の割合は1〜1000%、表示までの時間は1〜60000ms で指定してください");
        }
        if (features.maxUsers() != null && (features.maxUsers() < 1 || features.maxUsers() > 100_000)) {
            throw new IllegalArgumentException("最大ユーザー数の上限は1〜100000人で指定してください");
        }
        store.put("features", "default", features);
    }

    @GET
    @Path("/trino")
    public List<Model.Trino> trinos() {
        return store.list("trino", Model.Trino.class).stream().sorted(Comparator.comparing(Model.Trino::site)).toList();
    }

    /** サイトごとに1件。同じサイトは上書き。 */
    @PUT
    @Path("/trino")
    public void saveTrino(Model.Trino config) {
        checkTrino(config);
        guard.checkBase(config.url());
        if (!config.tokenUrl().isEmpty()) {
            guard.checkBase(config.tokenUrl());
        }
        store.put("trino", config.key(), config);
    }

    @DELETE
    @Path("/trino")
    public void removeTrino(@QueryParam("site") String site) {
        store.delete("trino", new Model.Trino(site, "", "", "", "", "", "").key());
    }

    @POST
    @Path("/trino/check")
    public void checkTrinoAccess(Model.Trino config) throws InterruptedException {
        checkTrino(config);
        guard.checkBase(config.url());
        if (!config.tokenUrl().isEmpty()) {
            guard.checkBase(config.tokenUrl());
        }
        try (var http = ScenarioClient.newHttpClient()) {
            new TrinoClient(http, config).query("SELECT 1");
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Trino に問い合わせできません: " + e.getMessage());
        }
    }

    /** 接続先のドメイン以外を確かめる。 */
    static void checkTrino(Model.Trino config) {
        if (!config.site().matches("[A-Za-z0-9\\-]{0,30}")) {
            throw new IllegalArgumentException("サイト名は英数字と - で30文字までです");
        }
        RunService.requireSecretName(config.authorization());
        RunService.requireSecretName(config.clientSecret());
        if (!config.tokenUrl().isEmpty() && (config.clientId().isEmpty() || config.clientSecret().isEmpty())) {
            throw new IllegalArgumentException("トークンの取得元を指定する場合は、クライアント ID と秘密の名前も入れてください");
        }
    }

    @GET
    @Path("/products")
    public List<Model.Product> products() {
        return store.list("products", Model.Product.class).stream()
                .sorted(Comparator.comparing(Model.Product::name)).toList();
    }

    public record ImportedProducts(int added, int skipped) {
    }

    /** 定義ファイルから登録する。Trino の表でないものは数えるだけ。同じ名前は上書き。 */
    @POST
    @Path("/products/import")
    public ImportedProducts importProducts(JsonNode file) {
        var parsed = parseProducts(file);
        parsed.products().forEach(p -> store.put("products", p.id(), p));
        return new ImportedProducts(parsed.products().size(), parsed.skipped());
    }

    record ParsedProducts(List<Model.Product> products, int skipped) {
    }

    /** すべて確かめて返す。保存はしない。 */
    static ParsedProducts parseProducts(JsonNode file) {
        var products = new ArrayList<Model.Product>();
        int skipped = 0;
        for (var p : file.path("products")) {
            if (!p.path("source").path("type").asString("").equals("trino")) {
                skipped++;
                continue;
            }
            var name = p.path("name").asString("");
            var product = new Model.Product(
                    UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(), name,
                    p.path("source").path("table").asString(""), p.path("timeColumn").asString(""),
                    strings(p.path("keyColumns")), strings(p.path("columns")),
                    p.path("loadEffect").asString("increase"), p.path("orderIdColumn").asString(""),
                    p.path("maxDelaySeconds").asInt(120), p.path("site").asString(""));
            checkProduct(product);
            products.add(product);
        }
        if (products.isEmpty()) {
            throw new IllegalArgumentException("Trino の表を指定したデータプロダクトがありません");
        }
        return new ParsedProducts(products, skipped);
    }

    private static List<String> strings(JsonNode array) {
        var out = new ArrayList<String>();
        array.forEach(n -> out.add(n.asString("")));
        return out;
    }

    /** 表と列の名前は SQL に入れるので、使える文字を限る。 */
    private static void checkProduct(Model.Product p) {
        var column = "[a-z_][a-z0-9_]*";
        var columns = new ArrayList<>(p.columns());
        columns.addAll(p.keyColumns());
        java.util.stream.Stream.of(p.timeColumn(), p.orderIdColumn()).filter(c -> !c.isEmpty())
                .forEach(columns::add);
        if (!p.name().matches("[A-Za-z0-9._-]{1,80}") || !p.table().matches(column + "(\\." + column + "){0,2}")
                || columns.stream().anyMatch(c -> !c.matches(column))
                || !List.of("increase", "sometimes", "none").contains(p.loadEffect()) || p.maxDelaySeconds() < 1) {
            throw new IllegalArgumentException("データプロダクトの定義が正しくありません: " + p.name());
        }
    }

    @DELETE
    @Path("/products/{id}")
    public void removeProduct(@PathParam("id") String id) {
        store.delete("products", id);
    }

    public record CatalogRequest(String url, boolean send) {
    }

    /** send が false なら、書く内容を返すだけで何も送らない。 */
    @POST
    @Path("/reports/{id}/catalog")
    public List<Catalog.Entry> catalog(@PathParam("id") String id, CatalogRequest request)
            throws InterruptedException {
        var report = report(id);
        if (report.products().isEmpty()) {
            throw new IllegalArgumentException("このレポートには、データプロダクトの結果がありません");
        }
        return Catalog.publish(report, guard.checkBase(request.url()), request.send());
    }

    @GET
    @Path("/reports/{id}/baselines")
    public List<ReportSummary> baselines(@PathParam("id") String id) {
        return earlier(report(id)).stream()
                .map(ReportSummary::of)
                .toList();
    }

    private List<Model.Report> earlier(Model.Report current) {
        return store.list("reports", Model.Report.class).stream()
                .filter(r -> r.startedAt().compareTo(current.startedAt()) < 0
                        && r.config().scenarioId().equals(current.config().scenarioId())
                        && r.config().mode().equals(current.config().mode())
                        && r.config().mix().equals(current.config().mix())
                        && r.config().thinking().equals(current.config().thinking())
                        && r.baseUrl().equals(current.baseUrl()))
                .sorted(Comparator.comparing(Model.Report::startedAt).reversed())
                .toList();
    }

    @GET
    @Path("/reports/{id}/export")
    @Produces(MediaType.WILDCARD)
    public Response export(@PathParam("id") String id, @QueryParam("format") String format) {
        var r = report(id);
        var type = format == null ? "html" : format;
        var body = switch (type) {
            case "csv" -> Exporter.csv(r);
            case "junit" -> Exporter.junit(r);
            case "html" -> Exporter.html(r, mapper.writeValueAsString(r),
                    mapper.writeValueAsString(earlier(r).stream().findFirst().orElse(null)), features().dataMesh());
            default -> throw new IllegalArgumentException("format は csv / html / junit です");
        };
        var ext = type.equals("junit") ? "xml" : type;
        var mime = Map.of("csv", "text/csv", "junit", "application/xml", "html", "text/html").get(type);
        return Response.ok(body).type(mime + ";charset=UTF-8")
                .header("Content-Disposition", "attachment; filename=\"gangi-" + r.id() + "." + ext + "\"").build();
    }
}
