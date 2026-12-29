package io.quarkusdroneshop.gangi.infrastructure.monitoring;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** 負荷をかける側が、対象のポートへ開いている TCP 接続の数。Linux の /proc から読む。 */
public final class Connections {
    private Connections() {
    }

    /** 読めない環境では null。同じ Pod の中から同じポートへの接続があれば、それも数える。 */
    public static Integer open(Set<Integer> ports) {
        int count = 0;
        boolean read = false;
        for (var file : new String[] { "/proc/net/tcp", "/proc/net/tcp6" }) {
            try (var lines = Files.lines(Path.of(file))) {
                count += (int) lines.filter(line -> established(line, ports)).count();
                read = true;
            } catch (IOException | java.io.UncheckedIOException e) {
                // Linux 以外では無い
            }
        }
        return read ? count : null;
    }

    /** 列は「番号 自分:ポート 相手:ポート 状態」。状態 01 が接続中。 */
    public static boolean established(String line, Set<Integer> ports) {
        var fields = line.strip().split("\\s+");
        if (fields.length < 4 || !fields[3].equals("01")) {
            return false;
        }
        var remote = fields[2];
        return ports.contains(Integer.parseInt(remote.substring(remote.lastIndexOf(':') + 1), 16));
    }
}
