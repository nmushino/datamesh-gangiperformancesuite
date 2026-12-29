package io.quarkusdroneshop.gangi.infrastructure.monitoring;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import io.quarkusdroneshop.gangi.domain.load.Stats;
import io.quarkusdroneshop.gangi.domain.monitoring.Disk;
import io.quarkusdroneshop.gangi.domain.monitoring.DiskResult;
import io.quarkusdroneshop.gangi.domain.monitoring.DiskSeries;
import io.quarkusdroneshop.gangi.domain.monitoring.IoStat;
import io.quarkusdroneshop.gangi.domain.monitoring.TrendPoint;
import io.quarkusdroneshop.gangi.domain.monitoring.VolumeStat;
import io.quarkusdroneshop.gangi.domain.scenario.Templates;
import tools.jackson.databind.ObjectMapper;

/** Prometheus に問い合わせて、PVC の使用率と、Pod のディスク読み書き量を記録する。 */
public final class DiskMonitor {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 読み書きの量は1秒あたりのバイト数。 */
    private static final class Io {
        double readSum;
        double readMax;
        double writeSum;
        double writeMax;
        int reads;
        int writes;
    }

    private final HttpClient http;
    private final Disk disk;
    private final Map<String, double[]> volumes = new LinkedHashMap<>();
    private final Map<String, Io> pods = new LinkedHashMap<>();
    private final Map<String, List<TrendPoint>> volumeSeries = new LinkedHashMap<>();
    private final List<TrendPoint> writeSeries = new ArrayList<>();
    private long started = System.nanoTime();
    private String error;
    private Thread thread;

    public DiskMonitor(HttpClient http, Disk disk) {
        this.http = http;
        this.disk = disk;
    }

    /** 問い合わせの式。namespace と PVC の指定は、登録時に使える文字を限っている。 */
    public static Map<String, String> queries(Disk d) {
        var volume = "{namespace=\"" + d.namespace() + "\""
                + (d.claim().isEmpty() ? "" : ",persistentvolumeclaim=~\".*" + d.claim() + ".*\"") + "}";
        var pod = "{namespace=\"" + d.namespace() + "\",pod!=\"\"}";
        var out = new LinkedHashMap<String, String>();
        out.put("usage", "100 * kubelet_volume_stats_used_bytes" + volume + " / kubelet_volume_stats_capacity_bytes"
                + volume);
        out.put("read", "sum by (pod) (rate(container_fs_reads_bytes_total" + pod + "[2m]))");
        out.put("write", "sum by (pod) (rate(container_fs_writes_bytes_total" + pod + "[2m]))");
        return out;
    }

    /** 1回の問い合わせ。ラベル label の値ごとの数値を返す。 */
    public Map<String, Double> query(String query, String label) throws IOException, InterruptedException {
        var url = disk.url().replaceAll("/+$", "") + "/api/v1/query?query="
                + URLEncoder.encode(query, StandardCharsets.UTF_8);
        var builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET();
        if (!disk.authorization().isEmpty()) {
            builder.header("Authorization", Templates.apply(disk.authorization(), Map.of()));
        }
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode());
        }
        var out = new LinkedHashMap<String, Double>();
        for (var row : JSON.readTree(response.body()).path("data").path("result")) {
            var value = Double.parseDouble(row.path("value").path(1).asString("NaN"));
            if (Double.isFinite(value)) {
                out.put(row.path("metric").path(label).asString(""), value);
            }
        }
        return out;
    }

    public void start() {
        started = System.nanoTime();
        thread = Thread.ofVirtual().name("gangi-disk").start(() -> {
            try {
                while (true) {
                    sample();
                    Thread.sleep(5000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void sample() throws InterruptedException {
        try {
            var q = queries(disk);
            var usage = query(q.get("usage"), "persistentvolumeclaim");
            var read = query(q.get("read"), "pod");
            var write = query(q.get("write"), "pod");
            synchronized (this) {
                int second = (int) ((System.nanoTime() - started) / 1_000_000_000L);
                usage.forEach((name, v) -> volumeSeries.computeIfAbsent(name, k -> new ArrayList<>())
                        .add(new TrendPoint(second, v)));
                if (!write.isEmpty()) {
                    writeSeries.add(new TrendPoint(second,
                            write.values().stream().mapToDouble(Double::doubleValue).sum() / 1048576));
                }
                usage.forEach((name, v) -> {
                    var s = volumes.computeIfAbsent(name, k -> new double[] { v, v, v });
                    s[1] = Math.max(s[1], v);
                    s[2] = v;
                });
                read.forEach((name, v) -> {
                    var io = pods.computeIfAbsent(name, k -> new Io());
                    io.readSum += v;
                    io.readMax = Math.max(io.readMax, v);
                    io.reads++;
                });
                write.forEach((name, v) -> {
                    var io = pods.computeIfAbsent(name, k -> new Io());
                    io.writeSum += v;
                    io.writeMax = Math.max(io.writeMax, v);
                    io.writes++;
                });
                error = usage.isEmpty() && read.isEmpty() && write.isEmpty() ? "該当する指標がありません" : null;
            }
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            synchronized (this) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }
    }

    public synchronized Map<String, List<TrendPoint>> volumeSeries() {
        var out = new LinkedHashMap<String, List<TrendPoint>>();
        volumeSeries.forEach((name, points) -> out.put(name, List.copyOf(points)));
        return out;
    }

    public synchronized List<TrendPoint> writeSeries() {
        return List.copyOf(writeSeries);
    }

    public String label() {
        return disk.name();
    }

    public Double limit() {
        return disk.maxUsedPercent();
    }

    /** 傾向の判断に渡す値。 */
    public synchronized DiskSeries series() {
        return new DiskSeries(label(), limit(), volumeSeries(), writeSeries());
    }

    public synchronized DiskResult result() {
        var claims = volumes.entrySet().stream()
                .map(e -> new VolumeStat(e.getKey(), Stats.round(e.getValue()[0]),
                        Stats.round(e.getValue()[1]), Stats.round(e.getValue()[2])))
                .sorted((a, b) -> Double.compare(b.maxPercent(), a.maxPercent())).toList();
        var io = new ArrayList<IoStat>();
        pods.forEach((name, p) -> io.add(new IoStat(name, Math.round(p.reads == 0 ? 0 : p.readSum / p.reads),
                Math.round(p.readMax), Math.round(p.writes == 0 ? 0 : p.writeSum / p.writes), Math.round(p.writeMax))));
        io.sort((a, b) -> Long.compare(b.writeMax() + b.readMax(), a.writeMax() + a.readMax()));
        boolean passed = disk.maxUsedPercent() == null
                || (!claims.isEmpty() && claims.stream().allMatch(c -> c.maxPercent() <= disk.maxUsedPercent()));
        return new DiskResult(disk.name(), disk.namespace(), claims, io.stream().limit(20).toList(),
                disk.maxUsedPercent(), passed, error);
    }

    public DiskResult finish() throws InterruptedException {
        if (thread != null) {
            thread.interrupt();
            thread.join();
        }
        sample();
        return result();
    }
}
