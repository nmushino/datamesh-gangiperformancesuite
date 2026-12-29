package io.quarkusdroneshop.gangi.infrastructure.run;

import java.net.http.HttpClient;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import io.quarkusdroneshop.gangi.domain.scenario.Step;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;

/** 指定された人数の仮想ユーザーを動かして負荷を出す。合否や人数の決め方は知らない。 */
final class LoadGenerator {

    /** 出した負荷の結果を受け取る。仮想ユーザーのスレッドから呼ぶ。 */
    interface Results {
        /** 1リクエストが返った。sent は送った時刻 (nanoTime)。 */
        void completed(int step, long sent, ScenarioClient.Result result);

        /** シナリオを最後まで実行したか、途中で失敗した。 */
        void scenarioEnded(int scenario, boolean failed);

        void failed(String message);

        /** 成功したステップ。応答から取り出した値は client にある。 */
        void succeeded(Step step, ScenarioClient client, long sent);
    }

    private final HttpClient http;
    private final List<Part> parts;
    private final List<List<Map<String, String>>> rows;
    private final int[] offsets;
    private final List<String> stepNames;
    private final boolean thinking;
    private final Results results;
    private final Map<Integer, Thread> users = new HashMap<>();
    /** 応答待ちのリクエストの送信時刻とステップ番号（仮想ユーザー番号ごと）。 */
    private final Map<Integer, long[]> inFlight = new ConcurrentHashMap<>();
    /** このプロセスが受け持つ仮想ユーザー番号は first, first + stride, …。 */
    private final int first;
    private final int stride;
    private volatile int target;
    private volatile boolean running = true;

    LoadGenerator(HttpClient http, List<Part> parts, List<List<Map<String, String>>> rows, int[] offsets,
            List<String> stepNames, boolean thinking, Results results, int first, int stride) {
        this.http = http;
        this.parts = parts;
        this.rows = rows;
        this.offsets = offsets;
        this.stepNames = stepNames;
        this.thinking = thinking;
        this.results = results;
        this.first = first;
        this.stride = stride;
    }

    /** 人数を変える。増えた分は stagger ミリ秒の中にずらして始め、減った分は今の送信が終わると抜ける。 */
    synchronized void setTarget(int count, int stagger) {
        target = count;
        for (int i = first; i < count; i += stride) {
            if (!users.containsKey(i)) {
                int index = i;
                var thread = Thread.ofVirtual().name("vu-" + i).unstarted(() -> user(index, stagger));
                users.put(i, thread);
                thread.start();
            }
        }
    }

    synchronized void stop() {
        running = false;
        users.values().forEach(Thread::interrupt);
    }

    int pending() {
        return inFlight.size();
    }

    /** 応答待ちのリクエストごとに、送った時刻とステップ番号を渡す。 */
    void forEachPending(BiConsumer<Long, Integer> action) {
        for (var pending : inFlight.values()) {
            action.accept(pending[0], (int) pending[1]);
        }
    }

    private synchronized boolean keep(int index) {
        if (running && index < target) {
            return true;
        }
        users.remove(index, Thread.currentThread());
        return false;
    }

    private void user(int index, int stagger) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(stagger));
            for (int iteration = 1; keep(index); iteration++) {
                // 繰り返しのたびに、割合に応じてシナリオを選ぶ
                int chosen = pick();
                var part = parts.get(chosen);
                var data = rows.get(chosen);
                var vars = new LinkedHashMap<String, String>();
                if (!data.isEmpty()) {
                    vars.putAll(data.get(index % data.size()));
                }
                vars.put("vu", String.valueOf(index + 1));
                vars.put("iteration", String.valueOf(iteration));
                var client = new ScenarioClient(http, part.base(), vars).allow(part.registered());
                for (int n = 0; n < part.scenario().steps().size() && running && index < target; n++) {
                    var step = part.scenario().steps().get(n);
                    int s = offsets[chosen] + n;
                    long sent = System.nanoTime();
                    inFlight.put(index, new long[] { sent, s });
                    var result = client.execute(step);
                    inFlight.remove(index);
                    if (!running) {
                        break;
                    }
                    results.completed(s, sent, result);
                    if (!result.ok() || n == part.scenario().steps().size() - 1) {
                        results.scenarioEnded(chosen, !result.ok());
                    }
                    if (!result.ok()) {
                        results.failed(stepNames.get(s) + ": " + result.error());
                        Thread.sleep(500);
                        break;
                    }
                    results.succeeded(step, client, sent);
                    // 入れない場合も、空回りしないように最低の間隔は空ける
                    int min = thinking ? Math.max(0, step.thinkMinMs()) : 0;
                    int max = thinking ? Math.max(min, step.thinkMaxMs()) : 0;
                    Thread.sleep(Math.max(10, min + ThreadLocalRandom.current().nextInt(max - min + 1)));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                users.remove(index, Thread.currentThread());
            }
        }
    }

    private int pick() {
        int point = ThreadLocalRandom.current().nextInt(parts.stream().mapToInt(Part::weight).sum());
        int i = 0;
        while (point >= parts.get(i).weight()) {
            point -= parts.get(i++).weight();
        }
        return i;
    }
}
