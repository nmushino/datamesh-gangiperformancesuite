package io.quarkusdroneshop.gangi.infrastructure.web;

import io.quarkusdroneshop.gangi.domain.dataproduct.ProductImport;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import io.quarkusdroneshop.gangi.domain.dataproduct.Product;
import io.quarkusdroneshop.gangi.domain.dataproduct.Trino;
import io.quarkusdroneshop.gangi.domain.monitoring.Disk;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.ClusterRegistry;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.KubeClient;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import io.smallrye.common.annotation.Blocking;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import tools.jackson.databind.JsonNode;

/** 1つの JSON から、ドメイン、クラスタ、監視Pod、Trino、ディスク監視、データプロダクトをまとめて登録する。 */
@Path("/api/setup")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class SetupResource {
    @Inject
    Store store;

    @Inject
    TargetGuard guard;

    @Inject
    ClusterRegistry registry;

    @Inject
    KubeClient kube;

    /** apply が false なら、登録する内容を確かめて返すだけ。 */
    public record Request(Boolean apply, Boolean consent, JsonNode file) {
    }

    /** トークンなどの値は返さない。 */
    public record Item(String kind, String name, boolean update) {
    }

    public record Result(List<Item> items, int skippedProducts, boolean applied) {
    }

    @POST
    public synchronized Result setup(Request request) {
        var file = request.file();
        if (file == null || !file.isObject()) {
            throw new IllegalArgumentException("設定の JSON を指定してください");
        }
        var items = new ArrayList<Item>();
        // 全部を確かめてから、まとめて保存する
        var saves = new ArrayList<Runnable>();

        var newHosts = new ArrayList<String>();
        var known = guard.allowed();
        for (var node : file.path("hosts")) {
            var host = TargetGuard.hostOf(node.isObject() ? node.path("host").asString("") : node.asString(""));
            if (known.contains(host) || newHosts.contains(host)) {
                continue;
            }
            newHosts.add(host);
            var note = node.path("note").asString("");
            items.add(new Item("ドメイン", host, false));
            saves.add(() -> guard.add(host, note, true));
        }
        boolean apply = Boolean.TRUE.equals(request.apply());
        if (apply && !newHosts.isEmpty() && !Boolean.TRUE.equals(request.consent())) {
            throw new IllegalArgumentException("「対象は自分が管理している、または許可を得た環境です」にチェックを入れてから、登録してください");
        }

        var clusters = new HashSet<>(kube.clusters());
        for (var node : file.path("clusters")) {
            var name = node.path("name").asString("");
            if (name.equals(KubeClient.LOCAL) || kube.fileClusters().contains(name)) {
                throw new IllegalArgumentException("この名前は使えません: " + name);
            }
            var stored = registry.prepare(name, node.path("url").asString(""), node.path("token").asString(""),
                    node.path("ca").asString(""));
            items.add(new Item("クラスタ", name, registry.find(name) != null));
            clusters.add(name);
            saves.add(() -> store.put("clusters", stored.name(), stored));
        }

        var targets = new ArrayList<>(store.list("targets", Monitoring.Target.class));
        for (var node : file.path("targets")) {
            var port = node.path("metricsPort");
            var t = new Monitoring.Target("", node.path("cluster").asString(""), node.path("namespace").asString(""),
                    node.path("kind").asString("Deployment"), node.path("name").asString("").strip(),
                    node.path("role").asString("app"), port.isNumber() ? port.asInt() : null,
                    node.path("metricsPath").asString("").strip());
            KubeClient.validate(t);
            if (!clusters.contains(t.cluster())) {
                throw new IllegalArgumentException("登録されていないクラスタです: " + t.cluster());
            }
            var old = targets.stream().filter(o -> o.cluster().equals(t.cluster())
                    && o.namespace().equals(t.namespace())
                    && o.kind().equals(t.kind()) && o.name().equals(t.name())).findFirst().orElse(null);
            var saved = new Monitoring.Target(old == null ? UUID.randomUUID().toString() : old.id(), t.cluster(),
                    t.namespace(), t.kind(), t.name(), t.role(), t.metricsPort(), t.metricsPath());
            items.add(new Item("監視Pod", t.cluster() + " / " + t.namespace() + " / " + t.name(), old != null));
            targets.remove(old);
            targets.add(saved);
            saves.add(() -> store.put("targets", saved.id(), saved));
        }

        var trinoNodes = new ArrayList<JsonNode>();
        if (file.path("trino").isArray()) {
            file.path("trino").forEach(trinoNodes::add);
        } else if (file.path("trino").isObject()) {
            trinoNodes.add(file.path("trino"));
        }
        var sites = store.list("trino", Trino.class).stream().map(Trino::site).toList();
        for (var node : trinoNodes) {
            var trino = new Trino(node.path("site").asString(""), node.path("url").asString(""),
                    node.path("user").asString(""), node.path("authorization").asString(""),
                    node.path("tokenUrl").asString(""), node.path("clientId").asString(""),
                    node.path("clientSecret").asString(""));
            Trino.validate(trino);
            guard.checkBase(trino.url(), newHosts);
            if (!trino.tokenUrl().isEmpty()) {
                guard.checkBase(trino.tokenUrl(), newHosts);
            }
            items.add(new Item("Trino", (trino.site().isEmpty() ? "" : trino.site() + " ") + trino.url(),
                    sites.contains(trino.site())));
            saves.add(() -> store.put("trino", trino.key(), trino));
        }

        var disks = store.list("disks", Disk.class);
        for (var node : file.path("disks")) {
            var name = node.path("name").asString("").strip();
            var old = disks.stream().filter(d -> d.name().equals(name)).findFirst().orElse(null);
            var max = node.path("maxUsedPercent");
            var disk = new Disk(old == null ? id("disk:" + name) : old.id(), name,
                    node.path("url").asString("").strip(), node.path("namespace").asString("").strip(),
                    node.path("claim").asString(""), node.path("authorization").asString(""),
                    max.isNumber() ? max.asDouble() : null);
            Disk.validate(disk);
            guard.checkBase(disk.url(), newHosts);
            items.add(new Item("ディスク監視", name, old != null));
            saves.add(() -> store.put("disks", disk.id(), disk));
        }

        int skipped = 0;
        if (file.has("products")) {
            var parsed = ProductImport.parse(file);
            skipped = parsed.skipped();
            var existing = store.list("products", Product.class).stream().map(Product::id).toList();
            for (var p : parsed.products()) {
                items.add(new Item("データプロダクト", p.name(), existing.contains(p.id())));
                saves.add(() -> store.put("products", p.id(), p));
            }
        }
        if (items.isEmpty()) {
            throw new IllegalArgumentException("登録する内容がありません");
        }
        if (apply) {
            saves.forEach(Runnable::run);
        }
        return new Result(items, skipped, apply);
    }

    private static String id(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
