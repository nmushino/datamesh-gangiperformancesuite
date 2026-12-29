package io.quarkusdroneshop.gangi.infrastructure.monitoring;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import io.quarkusdroneshop.gangi.domain.dataproduct.Product;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductCheck;
import io.quarkusdroneshop.gangi.infrastructure.external.TrinoClient;

/**
 * データプロダクトの表を Trino で読んで評価する。負荷の間は一番新しい行の遅れを測り、
 * 負荷の後に件数、重複、欠落、列を確かめる。表の時刻は UTC とみなす。
 */
public final class ProductMonitor {
    private static final String NOW = "CAST(current_timestamp AT TIME ZONE 'UTC' AS timestamp(3))";

    private final Map<String, TrinoClient> sites;
    private final List<Product> products;
    private final Map<String, Long> delays = new LinkedHashMap<>();
    private final long started = System.nanoTime();
    private Thread thread;

    /** sites は、サイト名ごとの接続先。空の名前は、登録の無いサイトに使う。 */
    public ProductMonitor(Map<String, TrinoClient> sites, List<Product> products) {
        this.sites = sites;
        this.products = products;
    }

    private TrinoClient trino(Product p) throws IOException {
        var client = sites.getOrDefault(p.site(), sites.get(""));
        if (client == null) {
            throw new IOException("このサイトの Trino が登録されていません: " + p.site());
        }
        return client;
    }

    public boolean needsOrderIds() {
        return products.stream().anyMatch(p -> !p.orderIdColumn().isEmpty());
    }

    public void start() {
        thread = Thread.ofVirtual().name("gangi-products").start(() -> {
            try {
                while (true) {
                    Thread.sleep(10_000);
                    for (var p : products) {
                        sample(p);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** 今までで一番大きい遅れを残す。読めない場合は、最後の評価で理由を出す。 */
    private void sample(Product p) throws InterruptedException {
        if (p.timeColumn().isEmpty()) {
            return;
        }
        try {
            var row = trino(p).query("SELECT date_diff('second', max(" + p.timeColumn() + "), " + NOW + ") FROM "
                    + p.table() + since(p)).getFirst();
            if (!row.path(0).isNull()) {
                synchronized (this) {
                    delays.merge(p.name(), Math.max(0, row.path(0).asLong()), Math::max);
                }
            }
        } catch (IOException | IllegalStateException e) {
            // 続ける
        }
    }

    private String since(Product p) {
        long seconds = (System.nanoTime() - started) / 1_000_000_000L + 1;
        return " WHERE " + p.timeColumn() + " >= " + NOW + " - INTERVAL '" + seconds + "' SECOND";
    }

    /** 負荷の測定を止める。 */
    public void stopSampling() throws InterruptedException {
        if (thread != null) {
            thread.interrupt();
            thread.join();
        }
        // 短い試験でも1回は測る。負荷の後に測ると、流れが止まった分が遅れに見える
        for (var p : products) {
            sample(p);
        }
    }

    public List<ProductCheck> evaluate(Set<String> orderIds) throws InterruptedException {
        var out = new ArrayList<ProductCheck>();
        for (var p : products) {
            out.add(check(p, orderIds));
        }
        return out;
    }

    private ProductCheck check(Product p, Set<String> orderIds) throws InterruptedException {
        Long rows = null;
        Long duplicates = null;
        Long sent = null;
        Long lost = null;
        Long delay;
        synchronized (this) {
            delay = delays.get(p.name());
        }
        var failed = new ArrayList<String>();
        try {
            var present = trino(p).query("SHOW COLUMNS FROM " + p.table()).stream()
                    .map(r -> r.path(0).asString("").toLowerCase(Locale.ROOT)).toList();
            var missing = p.columns().stream().filter(c -> !present.contains(c)).toList();
            if (!missing.isEmpty()) {
                return result(p, "fail", null, delay, null, null, null, "列がありません: " + String.join(", ", missing));
            }
            if (p.loadEffect().equals("none") || p.timeColumn().isEmpty()) {
                return result(p, "pass", null, null, null, null, null, "列だけを確かめました");
            }
            var where = since(p);
            rows = number(p, "SELECT count(*) FROM " + p.table() + where);
            if (rows == 0) {
                return p.loadEffect().equals("increase")
                        ? result(p, "fail", rows, delay, null, null, null, "負荷の間に行が増えていません")
                        : result(p, "unknown", rows, delay, null, null, null, "条件がそろわず、行が増えませんでした");
            }
            if (!p.keyColumns().isEmpty()) {
                var keys = String.join(", ", p.keyColumns());
                duplicates = number(p, "SELECT count(*) FROM (SELECT " + keys + " FROM " + p.table() + where
                        + " GROUP BY " + keys + " HAVING count(*) > 1) AS d");
                if (duplicates > 0) {
                    failed.add("重複があります");
                }
            }
            if (!p.orderIdColumn().isEmpty() && !orderIds.isEmpty()) {
                var ids = List.copyOf(orderIds);
                long found = 0;
                for (int i = 0; i < ids.size(); i += 500) {
                    var list = "'" + String.join("','", ids.subList(i, Math.min(ids.size(), i + 500))) + "'";
                    found += number(p, "SELECT count(DISTINCT " + p.orderIdColumn() + ") FROM " + p.table() + " WHERE "
                            + p.orderIdColumn() + " IN (" + list + ")");
                }
                sent = (long) ids.size();
                lost = sent - found;
                if (lost > 0) {
                    failed.add("届いていない注文があります");
                }
            }
            if (delay != null && delay > p.maxDelaySeconds()) {
                failed.add("遅れが基準を超えました");
            }
        } catch (IOException | IllegalStateException e) {
            return result(p, "unknown", rows, delay, duplicates, sent, lost,
                    "読み取れません: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        return result(p, failed.isEmpty() ? "pass" : "fail", rows, delay, duplicates, sent, lost,
                String.join("、", failed));
    }

    private long number(Product p, String sql) throws IOException, InterruptedException {
        return trino(p).query(sql).getFirst().path(0).asLong();
    }

    private static ProductCheck result(Product p, String verdict, Long rows, Long delay, Long duplicates,
            Long sent, Long lost, String note) {
        return new ProductCheck(p.name(), p.table(), verdict, rows, delay, p.maxDelaySeconds(), duplicates, sent,
                lost, note);
    }
}
