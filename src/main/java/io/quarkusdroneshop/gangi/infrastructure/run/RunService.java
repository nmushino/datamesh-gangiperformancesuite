package io.quarkusdroneshop.gangi.infrastructure.run;

import io.quarkusdroneshop.gangi.domain.settings.SecretReference;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.dataproduct.Product;
import io.quarkusdroneshop.gangi.domain.dataproduct.Trino;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.domain.monitoring.Disk;
import io.quarkusdroneshop.gangi.domain.monitoring.Lag;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.domain.scenario.Mix;
import io.quarkusdroneshop.gangi.domain.scenario.Scenario;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.domain.scenario.Templates;
import io.quarkusdroneshop.gangi.domain.settings.Features;
import io.quarkusdroneshop.gangi.infrastructure.external.Recorder;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.KubeClient;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.PodMonitor;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** 同時に動かすテストは1つだけ。 */
@ApplicationScoped
public class RunService {
    private static final Logger LOG = Logger.getLogger(RunService.class);

    @Inject
    Store store;

    @Inject
    TargetGuard guard;

    @Inject
    KubeClient kube;

    @Inject
    Recorder recorder;

    @Inject
    tools.jackson.databind.ObjectMapper mapper;

    @ConfigProperty(name = "gangi.monitor.interval-millis")
    int monitorIntervalMillis;

    @ConfigProperty(name = "gangi.max-users")
    int maxUsers;

    /** 負荷エージェントの URL。指定があれば、負荷はそちらで出す。 */
    @ConfigProperty(name = "gangi.workers")
    java.util.Optional<List<String>> workerUrls;

    @ConfigProperty(name = "gangi.worker.token")
    java.util.Optional<String> workerToken;

    private LoadRun run;

    public synchronized LoadRun start(RunConfig c) {
        if (run != null && run.active()) {
            throw new IllegalStateException("別のテストが実行中です");
        }
        if (!c.consent()) {
            throw new IllegalArgumentException("画面の一番下の「対象は自分が管理している、または許可を得た環境です」にチェックを入れてから、開始してください");
        }
        // 設定画面で変えた値があれば、起動時の設定より優先する
        int limit = store.list("features", Features.class).stream().map(Features::maxUsers)
                .filter(v -> v != null).findFirst().orElse(maxUsers);
        if (c.maxUsers() > limit) {
            throw new IllegalArgumentException("最大ユーザー数の上限は " + limit + " 人です（設定画面の「テストの上限」で変えられます）");
        }
        if (c.maxSeconds() < 0 || c.maxSeconds() > 86_400) {
            throw new IllegalArgumentException("完了時間は24時間以内で指定してください");
        }
        if (c.percentile() != 90 && c.percentile() != 95) {
            throw new IllegalArgumentException("応答時間の基準は p90 か p95 を選んでください");
        }
        // 人数を変えない試験（耐久テスト）だけ、長く流せる
        boolean endurance = c.mode().equals("normal") && c.startUsers() == c.maxUsers();
        if (c.stepSeconds() < 1 || c.stepSeconds() > (endurance ? 86_400 : 3600)) {
            throw new IllegalArgumentException("同じ人数で流す時間は1〜3600秒です（開始と最大が同じ通常テストは86400秒まで）");
        }
        if (!c.mode().equals("normal") && !c.mode().equals("limit") && !c.mode().equals("spike")) {
            throw new IllegalArgumentException("mode は normal / limit / spike です");
        }
        if (c.mode().equals("spike") && (c.maxUsers() <= c.startUsers() || c.soakSeconds() < 1)) {
            throw new IllegalArgumentException("スパイクテストは、急増の人数をふだんより多くし、急増を保つ時間を1秒以上にしてください");
        }
        if (c.precision() < 1 || c.repeats() < 1 || c.repeats() > 5 || c.cooldownSeconds() < 0
                || c.cooldownSeconds() > 600 || c.soakSeconds() < 0 || c.soakSeconds() > 3600) {
            throw new IllegalArgumentException("刻みは1人以上、回数は1〜5回、回復は0〜600秒、持続は0〜3600秒です");
        }
        boolean dataMesh = dataMesh();
        if (!dataMesh) {
            c = c.withoutDataMesh();
        }
        var parts = parts(c, dataMesh);
        var targets = c.targetIds().stream().map(id -> store.get("targets", id, Monitoring.Target.class)).toList();
        if (c.watchIds().size() > 5 || c.baselineSeconds() < 5 || c.baselineSeconds() > 600) {
            throw new IllegalArgumentException("影響を見るシナリオは5本まで、基準を測る時間は5〜600秒です");
        }
        var watched = c.watchIds().stream().map(id -> {
            var scenario = store.get("scenarios", id, Scenario.class);
            guard.checkArrivals(scenario.steps());
            guard.checkStepHosts(scenario.steps());
            return java.util.Map.entry(scenario, guard.checkBase(scenario.baseUrl()));
        }).toList();
        if (c.lags().size() > 5) {
            throw new IllegalArgumentException("コンシューマーラグの監視先は5つまでです");
        }
        var lagRequests = c.lags().stream().map(this::lagRequest).toList();
        var disks = c.diskIds().stream().map(id -> {
            var disk = store.get("disks", id, Disk.class);
            guard.checkBase(disk.url());
            return disk;
        }).toList();
        var trinos = trinos(c);
        if (c.render()) {
            // 記録用ブラウザが無ければ、始める前に知らせる
            recorder.get("/status");
        }
        var products = c.productIds().stream().map(id -> store.get("products", id, Product.class)).toList();
        var workers = workers();
        run = new LoadRun(parts, c, new PodMonitor(kube, targets, monitorIntervalMillis), workers, guard.allowed(),
                report -> {
            // ファイル名の順が実行順になるようにする
            store.put("reports", report.startedAt().replaceAll("[^0-9]", "").substring(0, 14) + "-" + report.id(),
                    report);
            LOG.infof("run %s finished: %s", report.id(), report.stopReason());
        });
        watched.forEach(w -> run.watch(w.getKey(), w.getValue()));
        for (int i = 0; i < lagRequests.size(); i++) {
            run.lag(c.lags().get(i), lagRequests.get(i));
        }
        disks.forEach(run::disk);
        if (!trinos.isEmpty()) {
            run.products(trinos, products);
        }
        if (c.render()) {
            run.render(recorder, mapper, guard.allowed());
        }
        run.start();
        return run;
    }

    /** 負荷エージェントを使わないなら null。 */
    private RemoteLoad.Workers workers() {
        var urls = workerUrls.orElse(List.of()).stream().map(String::strip).filter(u -> !u.isEmpty())
                .map(java.net.URI::create).toList();
        if (urls.isEmpty()) {
            return null;
        }
        var token = workerToken.filter(t -> !t.isBlank()).orElseThrow(
                () -> new IllegalStateException("負荷エージェントを使うには、GANGI_WORKER_TOKEN を指定してください"));
        var workers = WorkerAddresses.expand(urls);
        LOG.infof("using %d load workers: %s", workers.size(), workers);
        return new RemoteLoad.Workers(workers, token, mapper);
    }

    private List<Trino> trinos(RunConfig c) {
        if (c.productIds().isEmpty()) {
            return List.of();
        }
        if (c.settleSeconds() < 0 || c.settleSeconds() > 1800) {
            throw new IllegalArgumentException("反映を待つ時間は0〜1800秒です");
        }
        var trinos = store.list("trino", Trino.class);
        if (trinos.isEmpty()) {
            throw new IllegalArgumentException("「監視Pod」で Trino の接続先を登録してください");
        }
        trinos.forEach(t -> {
            guard.checkBase(t.url());
            if (!t.tokenUrl().isEmpty()) {
                guard.checkBase(t.tokenUrl());
            }
        });
        return trinos;
    }

    private java.net.http.HttpRequest lagRequest(Lag lag) {
        // 条件はレポートと定期実行に残るので、トークンそのものは受け付けない
        lag.headers().values().forEach(SecretReference::require);
        var builder = java.net.http.HttpRequest.newBuilder(guard.checkBase(lag.url()))
                .timeout(java.time.Duration.ofSeconds(10)).GET();
        lag.headers().forEach((k, v) -> builder.header(k, Templates.apply(v, java.util.Map.of())));
        return builder.build();
    }

    /** 実行するシナリオと割合。どのシナリオの対象も、登録したドメインに限る。 */
    boolean dataMesh() {
        return store.list("features", Features.class).stream().findFirst().map(Features::dataMesh)
                .orElse(true);
    }

    private List<Part> parts(RunConfig c, boolean dataMesh) {
        var mix = c.mix().isEmpty() ? List.of(new Mix(c.scenarioId(), 100)) : c.mix();
        if (mix.size() > 10 || mix.stream().map(Mix::scenarioId).distinct().count() != mix.size()
                || mix.stream().anyMatch(m -> m.weight() < 1 || m.weight() > 100)) {
            throw new IllegalArgumentException("シナリオは重複なしで10本まで、割合は1〜100で指定してください");
        }
        return mix.stream().map(m -> {
            var saved = store.get("scenarios", m.scenarioId(), Scenario.class);
            var scenario = dataMesh ? saved : new Scenario(saved.id(), saved.name(), saved.baseUrl(),
                    saved.steps().stream().map(Step::withoutArrival).toList(), saved.csv(), saved.updatedAt());
            guard.checkArrivals(scenario.steps());
            guard.checkStepHosts(scenario.steps());
            return new Part(scenario, guard.checkBase(scenario.baseUrl()), m.weight(), guard::permits);
        }).toList();
    }

    /** テストが動いていないときだけ実行する。終わったテストの画面は残す。 */
    public synchronized void whileNotRunning(String refusal, Runnable action) {
        if (run != null && run.active()) {
            throw new IllegalStateException(refusal);
        }
        action.run();
    }

    /** テストが動いていないときだけ実行する。実行中は、新しいテストを始めさせない。 */
    synchronized void whileIdle(Runnable action) {
        if (run != null && run.active()) {
            throw new IllegalStateException("テストの実行中は初期化できません。終わるか、停止してから行ってください");
        }
        action.run();
        // 消したレポートが「実行中」の画面に残らないようにする
        run = null;
    }

    public synchronized LoadRun current() {
        return run;
    }

    @PreDestroy
    void shutdown() {
        if (run != null) {
            run.stop("アプリの停止");
        }
    }
}
