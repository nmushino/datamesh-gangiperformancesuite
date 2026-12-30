package io.quarkusdroneshop.gangi.infrastructure.run;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

/** GANGI_WORKERS の指定を、負荷エージェント1台ずつの URL にする。 */
final class WorkerAddresses {

    private WorkerAddresses() {
    }

    /**
     * http の URL のホスト名が複数の IP を返せば、IP ごとに1台とする（OpenShift のヘッドレス Service）。
     * IPv4 があれば IPv4 だけを使う（同じ相手を二重に数えない）。https は証明書の名前が合うように、そのまま使う。
     */
    static List<URI> expand(List<URI> specified) {
        return specified.stream().flatMap(url -> each(url).stream()).distinct().toList();
    }

    private static List<URI> each(URI url) {
        if (!"http".equalsIgnoreCase(url.getScheme()) || url.getHost() == null) {
            return List.of(url);
        }
        try {
            var all = InetAddress.getAllByName(url.getHost());
            var v4 = Arrays.stream(all).filter(a -> a instanceof Inet4Address).toList();
            return (v4.isEmpty() ? Arrays.asList(all) : v4).stream().map(a -> withHost(url, a.getHostAddress()))
                    .sorted().toList();
        } catch (UnknownHostException e) {
            throw new IllegalStateException("負荷エージェントが見つかりません: " + url, e);
        }
    }

    private static URI withHost(URI url, String host) {
        try {
            return new URI(url.getScheme(), null, host, url.getPort(), url.getPath(), null, null);
        } catch (URISyntaxException e) {
            throw new IllegalStateException("負荷エージェントの URL が正しくありません: " + url, e);
        }
    }
}
