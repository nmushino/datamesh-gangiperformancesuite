package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.Comparator;
import java.util.List;
import io.quarkusdroneshop.gangi.domain.dataproduct.Product;
import io.quarkusdroneshop.gangi.domain.dataproduct.ProductImport;
import io.quarkusdroneshop.gangi.domain.dataproduct.Trino;
import io.quarkusdroneshop.gangi.infrastructure.external.TrinoClient;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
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
import tools.jackson.databind.JsonNode;

/** データプロダクトと Trino の登録。 */
@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class DataProductResource {
    @Inject
    Store store;

    @Inject
    TargetGuard guard;

    @GET
    @Path("/trino")
    public List<Trino> trinos() {
        return store.list("trino", Trino.class).stream().sorted(Comparator.comparing(Trino::site)).toList();
    }

    /** サイトごとに1件。同じサイトは上書き。 */
    @PUT
    @Path("/trino")
    public void saveTrino(Trino config) {
        Trino.validate(config);
        guard.checkBase(config.url());
        if (!config.tokenUrl().isEmpty()) {
            guard.checkBase(config.tokenUrl());
        }
        store.put("trino", config.key(), config);
    }

    @DELETE
    @Path("/trino")
    public void removeTrino(@QueryParam("site") String site) {
        store.delete("trino", new Trino(site, "", "", "", "", "", "").key());
    }

    @POST
    @Path("/trino/check")
    public void checkTrinoAccess(Trino config) throws InterruptedException {
        Trino.validate(config);
        guard.checkBase(config.url());
        if (!config.tokenUrl().isEmpty()) {
            guard.checkBase(config.tokenUrl());
        }
        try (var http = ScenarioClient.newHttpClient()) {
            new TrinoClient(http, config).query("SELECT 1");
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Trino に問い合わせできません: " + e.getMessage());
        }
    }

    @GET
    @Path("/products")
    public List<Product> products() {
        return store.list("products", Product.class).stream()
                .sorted(Comparator.comparing(Product::name)).toList();
    }

    public record ImportedProducts(int added, int skipped) {
    }

    /** 定義ファイルから登録する。Trino の表でないものは数えるだけ。同じ名前は上書き。 */
    @POST
    @Path("/products/import")
    public ImportedProducts importProducts(JsonNode file) {
        var parsed = ProductImport.parse(file);
        parsed.products().forEach(p -> store.put("products", p.id(), p));
        return new ImportedProducts(parsed.products().size(), parsed.skipped());
    }

    @DELETE
    @Path("/products/{id}")
    public void removeProduct(@PathParam("id") String id) {
        store.delete("products", id);
    }
}
