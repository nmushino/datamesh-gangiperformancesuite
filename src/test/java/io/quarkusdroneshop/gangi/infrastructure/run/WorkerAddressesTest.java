package io.quarkusdroneshop.gangi.infrastructure.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 負荷エージェントの指定を、1台ずつの URL にする。 */
class WorkerAddressesTest {

    @Test
    void ホスト名はIPにしIPv4があれば二重に数えない() {
        assertEquals(List.of(URI.create("http://127.0.0.1:8089")),
                WorkerAddresses.expand(List.of(URI.create("http://localhost:8089"),
                        URI.create("http://127.0.0.1:8089"))));
    }

    @Test
    void httpsはそのまま使う() {
        var url = URI.create("https://worker.example.invalid");
        assertEquals(List.of(url), WorkerAddresses.expand(List.of(url)));
    }

    @Test
    void 見つからないホストは知らせる() {
        var urls = List.of(URI.create("http://worker.example.invalid:8089"));
        assertThrows(IllegalStateException.class, () -> WorkerAddresses.expand(urls));
    }
}
