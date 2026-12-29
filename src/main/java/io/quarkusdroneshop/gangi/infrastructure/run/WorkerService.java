package io.quarkusdroneshop.gangi.infrastructure.run;

import java.net.http.HttpClient;
import java.util.List;
import java.util.stream.Collectors;
import io.quarkusdroneshop.gangi.domain.load.Segment;
import io.quarkusdroneshop.gangi.domain.report.Judge;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.Connections;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** 負荷生成役。司令役の指示どおりに仮想ユーザーを動かし、結果を返す。 */
@ApplicationScoped
public class WorkerService {
    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(WorkerService.class);
    /** 司令役の指示がこの時間とぎれたら、自分で止まる（負荷をかけ続けない）。 */
    private static final long SILENCE_NANOS = 10_000_000_000L;

    @Inject
    TargetGuard guard;

    private Job job;

    private static final class Job {
        String runId;
        HttpClient http;
        Tally tally;
        LoadGenerator generator;
        LocalLoad load;
        java.util.Set<Integer> ports;
        int segment = -1;
        volatile long heard = System.nanoTime();
        volatile boolean stopped;
    }

    public synchronized void prepare(Protocol.Plan plan) {
        halt();
        var parts = plan.parts().stream().map(p -> {
            var base = guard.checkBase(p.scenario().baseUrl(), plan.hosts());
            return new Part(p.scenario(), base, p.weight(), url -> permitted(url, plan.hosts()));
        }).toList();
        var catalogue = new Catalogue(parts);
        var next = new Job();
        next.runId = plan.runId();
        next.http = ScenarioClient.newHttpClient();
        next.tally = new Tally(catalogue.steps.size(), parts.size(), plan.config().mode().equals("normal"),
                (step, client, sent) -> { });
        next.generator = new LoadGenerator(next.http, parts, catalogue.rows, catalogue.offsets, catalogue.stepNames,
                plan.config().thinking(), next.tally, plan.index(), plan.count());
        next.load = new LocalLoad(next.generator, next.tally,
                new Judge(catalogue.steps, catalogue.stepNames, plan.config()));
        next.ports = parts.stream().map(p -> p.base().getPort() > 0 ? p.base().getPort()
                : "https".equalsIgnoreCase(p.base().getScheme()) ? 443 : 80).collect(Collectors.toSet());
        job = next;
        Thread.ofVirtual().name("gangi-watchdog").start(() -> watch(next));
    }

    private boolean permitted(String url, List<String> hosts) {
        try {
            guard.checkBase(url, hosts);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public synchronized Protocol.Reply apply(String runId, Protocol.Command command) {
        if (job == null || !job.runId.equals(runId) || job.stopped) {
            throw new IllegalStateException("このテストは準備されていないか、停止しています");
        }
        job.heard = System.nanoTime();
        while (job.segment < command.segment()) {
            job.segment++;
            // 司令役の区間の番号に合わせる（飛んだ番号があっても数がずれないようにする）
            var segment = new Segment(command.users(), command.phase(), command.warmupSeconds(), true);
            job.tally.open(segment);
            if (job.segment == command.segment()) {
                job.load.open(segment, command.staggerMillis());
            }
        }
        if (command.slow()) {
            job.load.countSlowPending();
        }
        if (command.stop()) {
            job.load.stop(command.unanswered());
            job.stopped = true;
        }
        var reply = new Protocol.Reply(job.tally.drain(), job.load.pending(), Connections.open(job.ports),
                job.load.cpu());
        if (job.stopped) {
            job.http.shutdownNow();
        }
        return reply;
    }

    private void watch(Job watched) {
        try {
            while (!watched.stopped) {
                Thread.sleep(500);
                if (System.nanoTime() - watched.heard > SILENCE_NANOS) {
                    synchronized (this) {
                        if (!watched.stopped) {
                            LOG.warnf("no command for run %s; stopping the load", watched.runId);
                            halt(watched);
                        }
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void halt(Job target) {
        target.stopped = true;
        target.generator.stop();
        target.http.shutdownNow();
    }

    @PreDestroy
    synchronized void halt() {
        if (job != null && !job.stopped) {
            halt(job);
        }
    }
}
