package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.Map;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/** 入力の誤りは 400、今はできない操作は 409 にして、理由を返す。 */
public class Errors {
    @ServerExceptionMapper
    public Response invalid(IllegalArgumentException e) {
        return Response.status(400).type(MediaType.APPLICATION_JSON).entity(Map.of("message", e.getMessage())).build();
    }

    @ServerExceptionMapper
    public Response conflict(IllegalStateException e) {
        return Response.status(409).type(MediaType.APPLICATION_JSON).entity(Map.of("message", e.getMessage())).build();
    }
}
