package io.quarkusdroneshop.gangi.infrastructure.web;

import java.net.URI;
import io.quarkusdroneshop.gangi.infrastructure.external.Recorder;
import io.vertx.core.Vertx;
import io.vertx.core.net.NetClient;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** 記録用ブラウザの画面 (VNC) を WebSocket で中継する。認証は API で発行した1回限りの切符。 */
@ApplicationScoped
public class RecordScreen {
    static final String PATH = "/record/screen";

    @ConfigProperty(name = "gangi.recorder.vnc-host")
    String vncHost;

    @ConfigProperty(name = "gangi.recorder.vnc-port")
    int vncPort;

    @Inject
    Recorder recorder;

    @Inject
    Vertx vertx;

    private NetClient net;

    void register(@Observes Router router) {
        router.route(PATH).handler(this::connect);
    }

    private void connect(RoutingContext rc) {
        var request = rc.request();
        if (!sameOrigin(request.getHeader("Origin"), request.getHeader("Host"))
                || !recorder.useTicket(request.getParam("ticket"))) {
            rc.response().setStatusCode(403).end();
            return;
        }
        synchronized (this) {
            if (net == null) {
                net = vertx.createNetClient();
            }
        }
        request.pause();
        net.connect(vncPort, vncHost).onComplete(connected -> {
            if (connected.failed()) {
                request.resume();
                rc.response().setStatusCode(502).end();
                return;
            }
            var socket = connected.result();
            socket.pause();
            request.resume();
            request.toWebSocket().onComplete(upgraded -> {
                if (upgraded.failed()) {
                    socket.close();
                    return;
                }
                var ws = upgraded.result();
                ws.binaryMessageHandler(data -> socket.write(data));
                socket.handler(data -> {
                    ws.writeBinaryMessage(data);
                    if (ws.writeQueueFull()) {
                        socket.pause();
                        ws.drainHandler(v -> socket.resume());
                    }
                });
                ws.closeHandler(v -> socket.close());
                socket.closeHandler(v -> ws.close());
                socket.resume();
            });
        });
    }

    static boolean sameOrigin(String origin, String host) {
        if (origin == null || host == null) {
            return false;
        }
        try {
            return host.equalsIgnoreCase(URI.create(origin).getRawAuthority());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
