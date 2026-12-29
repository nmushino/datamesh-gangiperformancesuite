package io.quarkusdroneshop.gangi;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.ObjectMapper;

/** コンシューマーラグを一定間隔で読む。Kafka Exporter の /metrics と Prometheus の問い合わせ結果に対応する。 */
final class LagMonitor {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern LINE = Pattern.compile("^([A-Za-z_:][A-Za-z0-9_:]*)\\{(.*)}\\s+([0-9.eE+-]+)");
    private static final Pattern LABEL = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)=\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** group と topic の組ごとのラグ（パーティションの合計）。 */
    record Key(String group, String topic) {
    }

    private final HttpClient http;
    private final Model.Lag config;
    private final HttpRequest request;
    private final Map<Key, long[]> stats = new LinkedHashMap<>();
    private final List<Model.LagPoint> points = new ArrayList<>();
    private final long started = System.nanoTime();
    private String error;
    private volatile Thread thread;

    LagMonitor(HttpClient http, Model.Lag config, HttpRequest request) {
        this.http = http;
        this.config = config;
        this.request = request;
    }

    void start() {
        sample();
        thread = Thread.ofVirtual().name("gangi-lag").start(() -> {
            try {
                while (true) {
                    Thread.sleep(3000);
                    sample();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void sample() {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                fail("HTTP " + response.statusCode());
                return;
            }
            add(parse(response.body(), config));
        } catch (IOException | RuntimeException e) {
            fail(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void fail(String message) {
        error = message;
    }

    private synchronized void add(Map<Key, Long> values) {
        if (values.isEmpty()) {
            error = "指定の指標がありません: " + config.metric();
            return;
        }
        long total = 0;
        for (var e : values.entrySet()) {
            long v = e.getValue();
            total += v;
            var s = stats.computeIfAbsent(e.getKey(), k -> new long[] { v, v, v });
            s[1] = Math.max(s[1], v);
            s[2] = v;
        }
        points.add(new Model.LagPoint((int) ((System.nanoTime() - started) / 1_000_000_000L), total));
    }

    static Map<Key, Long> parse(String body, Model.Lag config) {
        var out = new LinkedHashMap<Key, Long>();
        if (body.stripLeading().startsWith("{")) {
            for (var row : JSON.readTree(body).path("data").path("result")) {
                var labels = row.path("metric");
                put(out, config, labels.path("consumergroup").asString(""), labels.path("topic").asString(""),
                        Double.parseDouble(row.path("value").path(1).asString("0")));
            }
            return out;
        }
        body.lines().forEach(line -> {
            var m = LINE.matcher(line);
            if (!m.find() || !m.group(1).equals(config.metric())) {
                return;
            }
            var labels = new LinkedHashMap<String, String>();
            var l = LABEL.matcher(m.group(2));
            while (l.find()) {
                labels.put(l.group(1), l.group(2));
            }
            put(out, config, labels.getOrDefault("consumergroup", ""), labels.getOrDefault("topic", ""),
                    Double.parseDouble(m.group(3)));
        });
        return out;
    }

    private static void put(Map<Key, Long> out, Model.Lag config, String group, String topic, double value) {
        // -1 は、まだ読み取り位置が無いパーティション
        if (value >= 0 && (config.group().isEmpty() || group.contains(config.group()))) {
            out.merge(new Key(group, topic), Math.round(value), Long::sum);
        }
    }

    String name() {
        return config.name();
    }

    /** 画面に出す、直近の合計。まだ取れていなければ null。 */
    synchronized Long latest() {
        return points.isEmpty() ? null : points.get(points.size() - 1).total();
    }

    Model.LagResult finish() {
        if (thread != null) {
            thread.interrupt();
        }
        sample();
        synchronized (this) {
            var list = stats.entrySet().stream()
                    .map(e -> new Model.LagStat(e.getKey().group(), e.getKey().topic(), e.getValue()[0],
                            e.getValue()[1], e.getValue()[2]))
                    .sorted((a, b) -> Long.compare(b.max(), a.max())).toList();
            boolean passed = config.maxLag() == null
                    || (!list.isEmpty() && list.stream().allMatch(s -> s.max() <= config.maxLag()));
            var step = Math.max(1, points.size() / 600);
            var thinned = new ArrayList<Model.LagPoint>();
            for (int i = 0; i < points.size(); i += step) {
                thinned.add(points.get(i));
            }
            return new Model.LagResult(list, thinned, config.maxLag(), passed, error, config.name());
        }
    }
}
