package io.quarkusdroneshop.gangi.infrastructure.monitoring;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import io.quarkusdroneshop.gangi.domain.monitoring.Monitoring;
import io.quarkusdroneshop.gangi.domain.monitoring.QuarkusMetrics;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Kubernetes API のクライアント。接続先は設定にあるクラスタだけ（画面からURLは指定できない）。
 * 書き込むのは、このクラスタの負荷エージェントの台数（{@link #scale}）だけ。
 * 別クラスタは画面で登録するか、clusters-dir の &lt;名前&gt;.url / .token / .ca.crt で追加する。
 */
@ApplicationScoped
public class KubeClient {
    public static final String LOCAL = "このクラスタ";

    @ConfigProperty(name = "gangi.kube.url")
    String localUrl;

    @ConfigProperty(name = "gangi.kube.token-file")
    String localToken;

    @ConfigProperty(name = "gangi.kube.ca-file")
    String localCa;

    @ConfigProperty(name = "gangi.kube.clusters-dir")
    Optional<String> clustersDir;

    @ConfigProperty(name = "gangi.kube.namespace-file")
    String localNamespace;

    @Inject
    ObjectMapper mapper;

    @Inject
    ClusterRegistry registry;

    private final Map<String, HttpClient> clients = new ConcurrentHashMap<>();

    private record Cluster(String url, String token, String ca) {
    }

    public List<String> clusters() {
        var names = new ArrayList<String>();
        names.add(LOCAL);
        var found = new TreeSet<>(fileClusters());
        registry.all().forEach(c -> found.add(c.name()));
        names.addAll(found);
        return names;
    }

    /** Secret などでファイルとして置いたクラスタ。 */
    public List<String> fileClusters() {
        var names = new ArrayList<String>();
        clustersDir.map(Path::of).filter(Files::isDirectory).ifPresent(dir -> {
            try (var files = Files.list(dir)) {
                files.map(f -> f.getFileName().toString()).filter(f -> f.endsWith(".url"))
                        .forEach(f -> names.add(f.substring(0, f.length() - 4)));
            } catch (IOException e) {
                throw new IllegalStateException("クラスタ定義を読めません: " + e.getMessage());
            }
        });
        return names;
    }

    private Cluster cluster(String name) throws IOException {
        if (LOCAL.equals(name)) {
            return new Cluster(localUrl, read(Path.of(localToken)), read(Path.of(localCa)));
        }
        var registered = registry.find(name);
        if (registered != null) {
            return new Cluster(registered.url(), registered.token(), registered.ca());
        }
        if (!fileClusters().contains(name)) {
            throw new IllegalArgumentException("登録されていないクラスタです: " + name);
        }
        var dir = Path.of(clustersDir.orElseThrow());
        return new Cluster(Files.readString(dir.resolve(name + ".url")).strip(), read(dir.resolve(name + ".token")),
                read(dir.resolve(name + ".ca.crt")));
    }

    /** トークンは更新されるので毎回読む。無ければ空。 */
    private static String read(Path file) throws IOException {
        return Files.exists(file) ? Files.readString(file).strip() : "";
    }

    /** 接続できるかを確かめ、Pod の数を返す。 */
    public int countPods(String clusterName, String namespace) throws IOException, InterruptedException {
        if (namespace == null || !namespace.matches("[a-z0-9]([a-z0-9\\-]{0,61}[a-z0-9])?")) {
            throw new IllegalArgumentException("プロジェクト名が正しくありません");
        }
        return get(clusterName, "/api/v1/namespaces/" + namespace + "/pods").path("items").size();
    }

    /** Deployment の台数。desired は指定した数、ready は準備のできた数。 */
    public record Replicas(int desired, int ready) {
    }

    public Replicas replicas(String deployment) throws IOException, InterruptedException {
        var found = get(LOCAL, deploymentPath(deployment));
        return new Replicas(found.path("spec").path("replicas").asInt(0),
                found.path("status").path("readyReplicas").asInt(0));
    }

    public void scale(String deployment, int replicas) throws IOException, InterruptedException {
        send(LOCAL, deploymentPath(deployment) + "/scale", request -> request
                .header("Content-Type", "application/merge-patch+json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"spec\":{\"replicas\":" + replicas + "}}")));
    }

    /** このアプリが動いているプロジェクトの Deployment。 */
    private String deploymentPath(String deployment) throws IOException {
        var namespace = read(Path.of(localNamespace));
        if (namespace.isEmpty()) {
            throw new IOException("OpenShift の上で動いていないため、台数は変えられません");
        }
        return "/apis/apps/v1/namespaces/" + namespace + "/deployments/" + deployment;
    }

    private JsonNode get(String clusterName, String path) throws IOException, InterruptedException {
        return mapper.readTree(text(clusterName, path, "application/json"));
    }

    private String text(String clusterName, String path, String accept) throws IOException, InterruptedException {
        return send(clusterName, path, request -> request.header("Accept", accept));
    }

    private String send(String clusterName, String path, UnaryOperator<HttpRequest.Builder> prepare)
            throws IOException, InterruptedException {
        var cluster = cluster(clusterName);
        // CA を差し替えたら作り直す
        var http = clients.computeIfAbsent(clusterName + "\n" + cluster.ca(), n -> client(cluster.ca()));
        var request = HttpRequest.newBuilder(URI.create(cluster.url().replaceAll("/+$", "") + path))
                .timeout(Duration.ofSeconds(10));
        if (!cluster.token().isEmpty()) {
            request.header("Authorization", "Bearer " + cluster.token());
        }
        var response = http.send(prepare.apply(request).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            var reason = switch (response.statusCode()) {
                case 401 -> "クラスタの認証に失敗しました（401）";
                case 403 -> "権限がありません（403）";
                case 404 -> "見つかりません（404）";
                default -> "クラスタAPIが HTTP " + response.statusCode() + " を返しました";
            };
            throw new IOException(reason);
        }
        return response.body();
    }

    private static HttpClient client(String ca) {
        var builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5));
        if (!ca.isEmpty()) {
            try (var in = new ByteArrayInputStream(ca.getBytes(StandardCharsets.UTF_8))) {
                var store = KeyStore.getInstance(KeyStore.getDefaultType());
                store.load(null, null);
                int i = 0;
                for (var cert : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                    store.setCertificateEntry("ca" + i++, cert);
                }
                var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                trust.init(store);
                var ssl = SSLContext.getInstance("TLS");
                ssl.init(null, trust.getTrustManagers(), null);
                builder.sslContext(ssl);
            } catch (Exception e) {
                throw new IllegalStateException("CA証明書を読めません: " + e.getMessage());
            }
        }
        return builder.build();
    }

    public static void validate(Monitoring.Target t) {
        var name = "[a-z0-9]([a-z0-9.\\-]{0,251}[a-z0-9])?";
        if (t.namespace() == null || !t.namespace().matches(name)) {
            throw new IllegalArgumentException("プロジェクト名が正しくありません");
        }
        if (t.kind() == null || !t.kind().matches("Deployment|StatefulSet|label")) {
            throw new IllegalArgumentException("種類は Deployment / StatefulSet / ラベル です");
        }
        if (t.name() == null || t.name().isBlank() || (!t.kind().equals("label") && !t.name().matches(name))) {
            throw new IllegalArgumentException("名前（またはラベル）が正しくありません");
        }
        if (t.role() == null || !t.role().matches("app|db|load|other")) {
            throw new IllegalArgumentException("役割は app / db / load / other です");
        }
        if (t.metricsPort() != null && (t.metricsPort() < 1 || t.metricsPort() > 65535)) {
            throw new IllegalArgumentException("指標のポートは 1〜65535 です");
        }
        var path = t.metricsPath();
        if (path != null && !path.isEmpty() && (!path.matches("(/[A-Za-z0-9_\\-.]+)+") || path.contains(".."))) {
            throw new IllegalArgumentException("指標のパスは /q/metrics の形で指定してください");
        }
    }

    private String selector(Monitoring.Target t) throws IOException, InterruptedException {
        if (t.kind().equals("label")) {
            return t.name();
        }
        var resource = t.kind().equals("Deployment") ? "deployments" : "statefulsets";
        var labels = get(t.cluster(), "/apis/apps/v1/namespaces/" + t.namespace() + "/" + resource + "/" + t.name())
                .path("spec").path("selector").path("matchLabels");
        var selector = labels.properties().stream().map(e -> e.getKey() + "=" + e.getValue().asString(""))
                .collect(Collectors.joining(","));
        if (selector.isEmpty()) {
            throw new IOException("matchLabels が無いため、ラベルで登録してください");
        }
        return selector;
    }

    /** 対象の Pod と現在の使用量。 */
    public List<Monitoring.Pod> pods(Monitoring.Target t) throws IOException, InterruptedException {
        validate(t);
        var query = "?labelSelector=" + URLEncoder.encode(selector(t), StandardCharsets.UTF_8);
        var list = get(t.cluster(), "/api/v1/namespaces/" + t.namespace() + "/pods" + query);
        var usage = new HashMap<String, double[]>();
        var metrics = get(t.cluster(), "/apis/metrics.k8s.io/v1beta1/namespaces/" + t.namespace() + "/pods" + query);
        for (var item : metrics.path("items")) {
            var sum = new double[2];
            for (var c : item.path("containers")) {
                sum[0] += cpuMilli(c.path("usage").path("cpu").asString("0"));
                sum[1] += memoryMiB(c.path("usage").path("memory").asString("0"));
            }
            usage.put(item.path("metadata").path("name").asString(""), sum);
        }
        var pods = new ArrayList<Monitoring.Pod>();
        for (var item : list.path("items")) {
            var name = item.path("metadata").path("name").asString("");
            var phase = item.path("status").path("phase").asString("");
            if (phase.equals("Succeeded") || phase.equals("Failed")) {
                continue;
            }
            Double cpu = 0.0;
            Double memory = 0.0;
            for (var c : item.path("spec").path("containers")) {
                var limits = c.path("resources").path("limits");
                cpu = cpu == null || !limits.has("cpu") ? null
                        : (Double) (cpu + cpuMilli(limits.path("cpu").asString("0")));
                memory = memory == null || !limits.has("memory") ? null
                        : (Double) (memory + memoryMiB(limits.path("memory").asString("0")));
            }
            int restarts = 0;
            for (var c : item.path("status").path("containerStatuses")) {
                restarts += c.path("restartCount").asInt(0);
            }
            var used = usage.get(name);
            QuarkusMetrics.Reading jvm = null;
            String jvmError = null;
            if (t.metricsPort() != null && phase.equals("Running") && name.matches("[a-z0-9.\\-]+")) {
                // Pod ごとに読むため、クラスタAPI の Pod プロキシを使う
                var path = t.metricsPath() == null || t.metricsPath().isEmpty() ? "/q/metrics" : t.metricsPath();
                try {
                    jvm = QuarkusMetrics.parse(text(t.cluster(), "/api/v1/namespaces/" + t.namespace() + "/pods/" + name
                            + ":" + t.metricsPort() + "/proxy" + path, "text/plain"), System.nanoTime());
                } catch (IOException | IllegalArgumentException e) {
                    jvmError = "指標を取得できません: " + e.getMessage();
                }
            }
            pods.add(new Monitoring.Pod(name, phase, restarts, used == null ? null : used[0],
                    used == null ? null : used[1], cpu, memory, jvm, jvmError));
        }
        return pods;
    }

    public static double cpuMilli(String quantity) {
        return quantity(quantity) * 1000;
    }

    public static double memoryMiB(String quantity) {
        return quantity(quantity) / (1024 * 1024);
    }

    private static double quantity(String q) {
        var suffixes = new String[] { "Ki", "Mi", "Gi", "Ti", "n", "u", "m", "k", "M", "G", "T" };
        var factors = new double[] { 1024, 1024d * 1024, 1024d * 1024 * 1024, 1024d * 1024 * 1024 * 1024, 1e-9,
                1e-6, 1e-3, 1e3, 1e6, 1e9, 1e12 };
        for (int i = 0; i < suffixes.length; i++) {
            if (q.endsWith(suffixes[i])) {
                return Double.parseDouble(q.substring(0, q.length() - suffixes[i].length())) * factors[i];
            }
        }
        return Double.parseDouble(q);
    }
}
