package io.quarkusdroneshop.gangi.infrastructure.web;

import io.quarkusdroneshop.gangi.infrastructure.run.Protocol;
import io.quarkusdroneshop.gangi.infrastructure.run.WorkerService;
import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;

/** 負荷エージェントの受け口。役割とトークンは {@link AccessFilter} で確かめる。 */
@Path("/worker/run")
public class WorkerResource {
    @Inject
    WorkerService worker;

    @POST
    public void prepare(Protocol.Plan plan) {
        worker.prepare(plan);
    }

    @POST
    @Path("{id}")
    public Protocol.Reply command(@PathParam("id") String id, Protocol.Command command) {
        return worker.apply(id, command);
    }
}
