package io.quarkusdroneshop.kaidan;

/** Quarkus（Micrometer）の /q/metrics から、JVM と HTTP サーバーの値を読む。 */
public final class QuarkusMetrics {
    private QuarkusMetrics() {
    }

    /** ある時点の値。gcSeconds と requests、requestSeconds は起動からの累計。無いものは null。 */
    public record Reading(Double heapMiB, Double heapMaxMiB, Double threads, Double gcSeconds, Double requests,
            Double requestSeconds, long atNanos) {
    }

    static Reading parse(String text, long atNanos) {
        Double used = null;
        Double max = null;
        Double threads = null;
        Double gc = null;
        Double count = null;
        Double sum = null;
        for (var line : text.split("\n")) {
            line = line.strip();
            int space = line.lastIndexOf(' ');
            if (line.startsWith("#") || space < 0) {
                continue;
            }
            int brace = line.indexOf('{');
            var name = brace < 0 ? line.substring(0, space).strip() : line.substring(0, brace);
            var labels = brace < 0 ? "" : line.substring(brace, space);
            double value;
            try {
                value = Double.parseDouble(line.substring(space + 1));
            } catch (NumberFormatException e) {
                continue;
            }
            if (!Double.isFinite(value)) {
                continue;
            }
            boolean heap = labels.contains("area=\"heap\"");
            // 指標の読み取りや死活確認は、サーバーの応答に数えない
            boolean management = labels.contains("uri=\"/q/");
            switch (name) {
                case "jvm_memory_used_bytes" -> used = heap ? add(used, value) : used;
                // 上限の無い領域は -1
                case "jvm_memory_max_bytes" -> max = heap && value > 0 ? add(max, value) : max;
                case "jvm_threads_live_threads" -> threads = value;
                case "jvm_gc_pause_seconds_sum" -> gc = add(gc, value);
                case "http_server_requests_seconds_count" -> count = management ? count : add(count, value);
                case "http_server_requests_seconds_sum" -> sum = management ? sum : add(sum, value);
                default -> {
                }
            }
        }
        if (used == null && threads == null && count == null) {
            throw new IllegalArgumentException("Quarkus の指標がありません（quarkus-micrometer-registry-prometheus が必要です）");
        }
        return new Reading(mib(used), mib(max), threads, gc, count, sum, atNanos);
    }

    private static Double add(Double total, double value) {
        return total == null ? value : total + value;
    }

    private static Double mib(Double bytes) {
        return bytes == null ? null : bytes / (1024 * 1024);
    }
}
