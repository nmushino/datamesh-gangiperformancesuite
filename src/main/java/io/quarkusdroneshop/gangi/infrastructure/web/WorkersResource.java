package io.quarkusdroneshop.gangi.infrastructure.web;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.KubeClient;
import io.quarkusdroneshop.gangi.infrastructure.run.RunService;
import io.smallrye.common.annotation.Blocking;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** 負荷エージェントの台数の確認と変更。 */
@Path("/api/workers")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class WorkersResource {
    static final int MAX = 20;

    @Inject
    KubeClient kube;

    @Inject
    RunService runs;

    @ConfigProperty(name = "gangi.workers")
    Optional<List<String>> workers;

    @ConfigProperty(name = "gangi.worker.deployment")
    String deployment;

    /** enabled は負荷エージェントを使う設定か。台数を読めなければ、replicas と ready は null で message に理由。 */
    public record Workers(boolean enabled, Integer replicas, Integer ready, int max, String message) {
    }

    public record Change(int replicas) {
    }

    @GET
    public Workers workers() throws InterruptedException {
        if (!enabled()) {
            return new Workers(false, null, null, MAX, null);
        }
        try {
            var now = kube.replicas(deployment);
            return new Workers(true, now.desired(), now.ready(), MAX, null);
        } catch (IOException e) {
            return new Workers(true, null, null, MAX, e.getMessage());
        }
    }

    @PUT
    public Workers change(Change request) throws InterruptedException {
        if (!enabled()) {
            throw new IllegalArgumentException("負荷エージェントを使う設定になっていません");
        }
        if (request == null || request.replicas() < 1 || request.replicas() > MAX) {
            throw new IllegalArgumentException("負荷エージェントの台数は1〜20で指定してください");
        }
        runs.whileNotRunning("テストの実行中は、台数を変えられません", () -> {
            try {
                kube.scale(deployment, request.replicas());
            } catch (IOException e) {
                throw new IllegalStateException("台数を変えられません: " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("台数の変更が中断されました", e);
            }
        });
        return workers();
    }

    private boolean enabled() {
        return workers.orElse(List.of()).stream().anyMatch(u -> !u.isBlank());
    }
}
