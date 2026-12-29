package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.List;
import io.quarkusdroneshop.gangi.domain.load.LevelPlan;
import io.quarkusdroneshop.gangi.domain.load.RunConfig;
import io.quarkusdroneshop.gangi.infrastructure.run.LoadRun;
import io.quarkusdroneshop.gangi.infrastructure.run.RunService;
import io.quarkusdroneshop.gangi.infrastructure.run.Schedules;
import io.smallrye.common.annotation.Blocking;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** テストの実行と定期実行。 */
@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class RunResource {
    @Inject
    RunService runs;

    @Inject
    Schedules schedules;

    @Inject
    ReportLibrary library;

    @GET
    @Path("/plan")
    public List<Integer> plan(@QueryParam("start") int start, @QueryParam("max") int max,
            @QueryParam("min") int min, @QueryParam("inc") int inc, @QueryParam("seed") long seed) {
        return LevelPlan.levels(start, max, min, inc, seed);
    }

    @POST
    @Path("/run")
    public LoadRun.Status start(RunConfig config) {
        // 画面からの実行は、定期実行の印を付けない
        return runs.start(config.startedBySchedule(false)).status();
    }

    @GET
    @Path("/run")
    public Response status() {
        var run = runs.current();
        return run == null ? Response.noContent().build() : Response.ok(run.status()).build();
    }

    public record Control(Integer users, Boolean hold, Boolean stop) {
    }

    @POST
    @Path("/run/control")
    public LoadRun.Status control(Control c) {
        var run = runs.current();
        if (run == null || !run.active()) {
            throw new IllegalStateException("実行中のテストはありません");
        }
        if (Boolean.TRUE.equals(c.stop())) {
            run.stop("手動で停止");
        }
        if ((c.hold() != null || c.users() != null) && run.searching()) {
            throw new IllegalStateException("限界を探している間は、人数を手で変えられません");
        }
        if (c.hold() != null) {
            run.hold(c.hold());
        }
        if (c.users() != null) {
            int max = run.status().maxUsers();
            if (c.users() < 1 || c.users() > max) {
                throw new IllegalArgumentException("人数は1〜" + max + "人で指定してください");
            }
            run.setTarget(c.users());
        }
        return run.status();
    }

    public record ScheduleRequest(String reportId, List<Integer> days, String time, String zone, boolean consent) {
    }

    public record Enabled(boolean enabled) {
    }

    @GET
    @Path("/schedules")
    public List<Schedules.Schedule> schedules() {
        return schedules.all();
    }

    @POST
    @Path("/schedules")
    public Schedules.Schedule schedule(ScheduleRequest r) {
        return schedules.create(library.find(r.reportId()), r.days(), r.time(), r.zone(), r.consent());
    }

    @PUT
    @Path("/schedules/{id}/enabled")
    public void enableSchedule(@PathParam("id") String id, Enabled e) {
        schedules.enable(id, e.enabled());
    }

    @DELETE
    @Path("/schedules/{id}")
    public void deleteSchedule(@PathParam("id") String id) {
        schedules.delete(id);
    }
}
