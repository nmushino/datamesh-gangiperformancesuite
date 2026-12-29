package io.quarkusdroneshop.demo;

import java.sql.SQLException;

import javax.sql.DataSource;

import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/** 負荷をかける練習用のアプリ。/work は CPU とヒープ、/db は接続プールを使う。 */
@Path("/")
public class DemoResource {
    @Inject
    DataSource database;

    /** 接続を指定の時間だけ持ったままにする。同時に多く呼ぶと、接続待ちになる。 */
    @GET
    @Path("/db")
    @Produces(MediaType.TEXT_PLAIN)
    public String db(@QueryParam("ms") @DefaultValue("50") int ms) throws SQLException, InterruptedException {
        try (var connection = database.getConnection(); var statement = connection.createStatement()) {
            statement.execute("SELECT 1");
            Thread.sleep(Math.clamp(ms, 0, 2000));
            return "ok";
        }
    }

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
