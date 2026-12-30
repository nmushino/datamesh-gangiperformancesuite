package io.quarkusdroneshop.gangi.infrastructure.run;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import io.quarkusdroneshop.gangi.domain.load.Segment;
import io.quarkusdroneshop.gangi.infrastructure.http.ArrivalTracker;

/** 負荷エージェントに指示を出し、結果を集める。 */
final class RemoteLoad implements LoadSource {
    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(RemoteLoad.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final long INTERVAL_MILLIS = 200;
    /** 到達確認の待ち時間は最大120秒なので、それより少し長く待つ。 */
    private static final Duration CHECK_WAIT = Duration.ofSeconds(130);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final Workers workers;
    private final String runId;
    private final Tally tally;
    private final ArrivalTracker arrivals;
    private final Set<String> orderIds;
    private volatile int checking;
    private int segment = -1;
    private int stagger = 1000;
    private boolean stopped;
    private volatile String lost;
    private volatile int pending;
    private volatile Integer connections;
    private volatile double cpu;

    RemoteLoad(Workers workers, Protocol.Plan plan, Tally tally, ArrivalTracker arrivals,
            Set<String> orderIds) {
        this.workers = workers;
        this.runId = plan.runId();
        this.tally = tally;
        this.arrivals = arrivals;
        this.orderIds = orderIds;
        var sent = new ArrayList<CompletableFuture<HttpResponse<String>>>();
        for (int i = 0; i < workers.urls().size(); i++) {
            var mine = new Protocol.Plan(runId, plan.config(), plan.parts(), plan.hosts(), i, workers.urls().size());
            sent.add(post(workers.urls().get(i), "/worker/run", mine));
        }
        for (int i = 0; i < sent.size(); i++) {
            var url = workers.urls().get(i);
            try {
                var response = sent.get(i).join();
                if (response.statusCode() != 204) {
                    throw new IllegalStateException("負荷エージェントが準備できません（" + url + "、HTTP " + response.statusCode() + "）: "
                            + response.body());
                }
            } catch (CompletionException e) {
                throw new IllegalStateException("負荷エージェントに接続できません: " + url, e);
            }
        }
        Thread.ofVirtual().name("gangi-workers").start(this::poll);
    }

    private void poll() {
        try {
            while (!done()) {
                Thread.sleep(INTERVAL_MILLIS);
                sync(false, false, false);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized boolean done() {
        return stopped || lost != null;
    }

    @Override
    public void awaitChecks() throws InterruptedException {
        long deadline = System.nanoTime() + CHECK_WAIT.toNanos();
        while (checking > 0 && lost == null && System.nanoTime() < deadline) {
            Thread.sleep(INTERVAL_MILLIS);
            sync(false, false, false);
        }
    }

    @Override
    public synchronized void open(Segment opened, int staggerMillis) {
        segment = tally.segments().size() - 1;
        stagger = staggerMillis;
        sync(false, false, false);
    }

    @Override
    public void countSlowPending() {
        sync(true, false, false);
    }

    @Override
    public synchronized void stop(boolean unanswered) {
        sync(false, true, unanswered);
        stopped = true;
    }

    private synchronized void sync(boolean slow, boolean stop, boolean unanswered) {
        if (lost != null) {
            return;
        }
        var now = segment < 0 ? null : tally.segments().get(segment);
        var command = new Protocol.Command(segment, now == null ? 0 : now.users(), now == null ? null : now.phase(),
                now == null ? 0 : (int) ((now.measureFrom() - now.startNanos()) / 1_000_000_000L), stagger, slow, stop,
                unanswered);
        var sent = workers.urls().stream().map(u -> post(u, "/worker/run/" + runId, command)).toList();
        int waiting = 0;
        int unfinished = 0;
        Integer open = null;
        double busiest = 0;
        // 1台が失敗しても、ほかの台の結果は取り込み、止める指示も届ける
        for (int i = 0; i < sent.size(); i++) {
            var url = workers.urls().get(i);
            try {
                var response = sent.get(i).join();
                if (response.statusCode() != 200) {
                    lose(url, "HTTP " + response.statusCode());
                    continue;
                }
                var reply = workers.mapper().readValue(response.body(), Protocol.Reply.class);
                tally.merge(reply.delta());
                arrivals.merge(reply.arrivals());
                reply.orderIds().stream().filter(x -> orderIds.size() < 5000).forEach(orderIds::add);
                unfinished += reply.checking();
                waiting += reply.pending();
                if (reply.connections() != null) {
                    open = (open == null ? 0 : open) + reply.connections();
                }
                busiest = Math.max(busiest, reply.cpu());
            } catch (CompletionException e) {
                lose(url, String.valueOf(e.getCause()));
            } catch (RuntimeException e) {
                LOG.error("cannot read a worker reply", e);
                lose(url, e.getMessage());
            }
        }
        pending = waiting;
        checking = unfinished;
        connections = open;
        cpu = busiest;
    }

    private void lose(URI url, String why) {
        LOG.errorf("lost worker %s: %s", url, why);
        lost = "負荷エージェントと通信できません（" + url + "）";
    }

    private CompletableFuture<HttpResponse<String>> post(URI worker, String path, Object body) {
        var request = HttpRequest.newBuilder(URI.create(worker.toString().replaceAll("/+$", "") + path))
                .timeout(TIMEOUT).header("Content-Type", "application/json")
                .header(Protocol.TOKEN_HEADER, workers.token())
                .POST(HttpRequest.BodyPublishers.ofByteArray(workers.mapper().writeValueAsBytes(body))).build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    @Override
    public int pending() {
        return pending;
    }

    @Override
    public Integer connections(Set<Integer> ports) {
        return connections;
    }

    @Override
    public double cpu() {
        return cpu;
    }

    @Override
    public String lost() {
        return lost;
    }

    /** 負荷エージェントの一覧。 */
    record Workers(List<URI> urls, String token, tools.jackson.databind.ObjectMapper mapper) {
    }
}
