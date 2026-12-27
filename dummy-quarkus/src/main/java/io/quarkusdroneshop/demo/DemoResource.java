package io.quarkusdroneshop.demo;

import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/** 負荷をかける練習用のアプリ。/work は CPU とヒープを使う。 */
@Path("/")
public class DemoResource {
    @GET
    @Produces(MediaType.TEXT_HTML)
    public String index() {
        return "<!doctype html><meta charset=\"utf-8\"><h1>Quarkus ダミー</h1><p><a href=\"/work\">処理する</a></p>";
    }

    @GET
    @Path("/work")
    @Produces(MediaType.TEXT_PLAIN)
    public String work(@QueryParam("ms") @DefaultValue("20") int ms, @QueryParam("mb") @DefaultValue("2") int mb) {
        var garbage = new byte[Math.clamp(mb, 0, 20)][1024 * 1024];
        long end = System.nanoTime() + Math.clamp(ms, 0, 1000) * 1_000_000L;
        long spins = 0;
        while (System.nanoTime() < end) {
            spins++;
        }
        return "ok " + garbage.length + " " + (spins > 0);
    }
}
