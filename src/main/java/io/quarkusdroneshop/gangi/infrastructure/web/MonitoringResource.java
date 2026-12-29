package io.quarkusdroneshop.gangi.infrastructure.web;

import java.io.IOException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import io.quarkusdroneshop.gangi.domain.monitoring.Disk;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.ClusterRegistry;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.DiskMonitor;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.KubeClient;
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

/** 監視の対象（クラスタ、Pod、ディスク）の登録。 */
@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class MonitoringResource {
    @Inject
    Store store;

    @Inject
    TargetGuard guard;

    @Inject
    KubeClient kube;

    @Inject
    ClusterRegistry registry;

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

    /** 比べる相手: 同じシナリオ・対象・試験の種類で、これより前に実行したもの（新しい順）。 */
    @GET
    @Path("/disks")
    public List<Disk> disks() {
        return store.list("disks", Disk.class);
    }

    @POST
    @Path("/disks")
    public Disk addDisk(Disk d) {
        checkDisk(d);
        var id = UUID.randomUUID().toString();
        var saved = new Disk(id, d.name().strip(), d.url().strip(), d.namespace().strip(), d.claim(),
                d.authorization(), d.maxUsedPercent());
        store.put("disks", id, saved);
        return saved;
    }

    /** 1回だけ問い合わせて、読める値の件数を返す。 */
    @POST
    @Path("/disks/check")
    public Map<String, Integer> checkDiskAccess(Disk d) throws InterruptedException {
        checkDisk(d);
        var out = new LinkedHashMap<String, Integer>();
        try (var http = ScenarioClient.newHttpClient()) {
            var monitor = new DiskMonitor(http, d);
            for (var q : DiskMonitor.queries(d).entrySet()) {
                out.put(q.getKey(), monitor.query(q.getValue(),
                        q.getKey().equals("usage") ? "persistentvolumeclaim" : "pod").size());
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Prometheus に問い合わせできません: " + e.getMessage());
        }
        return out;
    }

    @DELETE
    @Path("/disks/{id}")
    public void removeDisk(@PathParam("id") String id) {
        store.delete("disks", id);
    }

    private void checkDisk(Disk d) {
        Disk.validate(d);
        guard.checkBase(d.url().strip());
    }
}
