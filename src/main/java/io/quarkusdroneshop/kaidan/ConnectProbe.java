package io.quarkusdroneshop.kaidan;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;

/** テスト中に相手への TCP 接続時間を測り、ネットワークや入口が原因でないかを確かめる。 */
final class ConnectProbe {
    private static final int INTERVAL_MILLIS = 3000;
    private static final int TIMEOUT_MILLIS = 5000;
    private static final int KEEP = 200;

    record Sample(int second, int users, double ms) {
    }

    private final List<URI> targets;
    private final IntSupplier users;
    private final List<Sample> samples = new ArrayList<>();
    private long probes;
    private long failures;
    private Thread thread;

    ConnectProbe(List<URI> bases, IntSupplier users) {
        this.targets = bases.stream().map(u -> URI.create("tcp://" + u.getHost() + ":" + port(u))).distinct().toList();
        this.users = users;
    }

    private static int port(URI u) {
        return u.getPort() > 0 ? u.getPort() : "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80;
    }

    void start() {
        long started = System.nanoTime();
        thread = Thread.ofVirtual().name("kaidan-connect").start(() -> {
            try {
                while (true) {
                    once((int) ((System.nanoTime() - started) / 1_000_000_000L));
                    Thread.sleep(INTERVAL_MILLIS);
                }
            } catch (InterruptedException e) {
                // テストの終了
            }
        });
    }

    private void once(int second) throws InterruptedException {
        double slowest = -1;
        int failed = 0;
        int current = users.getAsInt();
        for (var target : targets) {
            long from = System.nanoTime();
            try (var socket = new Socket()) {
                socket.connect(new InetSocketAddress(target.getHost(), target.getPort()), TIMEOUT_MILLIS);
                slowest = Math.max(slowest, (System.nanoTime() - from) / 1e6);
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                failed++;
            }
        }
        synchronized (this) {
            probes += targets.size();
            failures += failed;
            if (slowest >= 0 && current > 0) {
                samples.add(new Sample(second, current, slowest));
            }
        }
    }

    Model.Network finish(long noResponse) throws InterruptedException {
        if (thread != null) {
            thread.interrupt();
            thread.join(TIMEOUT_MILLIS);
        }
        synchronized (this) {
            return summarize(targets.stream().map(t -> t.getHost() + ":" + t.getPort()).toList(), samples, probes,
                    failures, noResponse);
        }
    }

    /** 人数が最も少ないときと多いときの接続時間（中央値）を比べる。 */
    static Model.Network summarize(List<String> targets, List<Sample> samples, long probes, long failures,
            long noResponse) {
        int low = samples.stream().mapToInt(Sample::users).min().orElse(0);
        int high = samples.stream().mapToInt(Sample::users).max().orElse(0);
        Double lowMs = median(samples, low);
        Double highMs = median(samples, high);
        boolean changed = lowMs != null && highMs != null && highMs > lowMs * 2 && highMs - lowMs > 5;
        boolean slow = lowMs != null && lowMs >= 100;
        int step = Math.max(1, (samples.size() + KEEP - 1) / KEEP);
        var points = new ArrayList<Model.TrendPoint>();
        for (int i = 0; i < samples.size(); i += step) {
            points.add(new Model.TrendPoint(samples.get(i).second(), Stats.round(samples.get(i).ms())));
        }
        return new Model.Network(targets, low, lowMs, high, highMs, probes, failures, noResponse, changed, slow, points);
    }

    private static Double median(List<Sample> samples, int users) {
        var ms = samples.stream().filter(s -> s.users() == users).mapToDouble(Sample::ms).sorted().toArray();
        return ms.length == 0 ? null : Stats.round(ms[ms.length / 2]);
    }
}
