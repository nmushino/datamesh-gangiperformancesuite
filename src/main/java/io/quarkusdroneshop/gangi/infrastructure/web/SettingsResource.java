package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.List;
import java.util.Map;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkusdroneshop.gangi.domain.settings.Features;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import io.quarkusdroneshop.gangi.infrastructure.run.Schedules;
import io.smallrye.common.annotation.Blocking;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/** ドメイン登録、機能の設定、初期化、利用者。 */
@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class SettingsResource {
    @Inject
    SecurityIdentity identity;

    @Inject
    Store store;

    @Inject
    TargetGuard guard;

    @Inject
    Schedules schedules;

    @Inject
    ReportLibrary library;

    @GET
    @Path("/settings")
    public Map<String, Object> settings() {
        return Map.of("allowedHosts", guard.allowed());
    }

    public record ResetRequest(boolean confirm) {
    }

    /** 設定以外の登録と結果をすべて消す。元に戻せない。 */
    @POST
    @Path("/reset")
    public void reset(ResetRequest request) {
        if (request == null || !request.confirm()) {
            throw new IllegalArgumentException("元に戻せないことを確認してから、初期化してください");
        }
        schedules.reset();
    }

    public record HostRequest(String host, String note, boolean consent) {
    }

    @GET
    @Path("/hosts")
    public List<TargetGuard.Entry> hosts() {
        return guard.entries();
    }

    @POST
    @Path("/hosts")
    public TargetGuard.Host addHost(HostRequest request) {
        return guard.add(request.host(), request.note(), request.consent());
    }

    @jakarta.ws.rs.DELETE
    @Path("/hosts/{host}")
    public void removeHost(@jakarta.ws.rs.PathParam("host") String host) {
        guard.remove(host);
    }

    public record Me(String user) {
    }

    /** Keycloak でログインしている利用者。使わない構成では null。 */
    @GET
    @Path("/me")
    public Me me() {
        return new Me(identity.isAnonymous() ? null : identity.getPrincipal().getName());
    }

    @GET
    @Path("/features")
    public Features features() {
        return library.features();
    }

    private static boolean outOfRange(Integer value) {
        return value != null && (value < 1 || value > 100_000_000);
    }

    @PUT
    @Path("/features")
    public void saveFeatures(Features features) {
        if (features.missPercent() < 1 || features.missPercent() > 1000 || features.renderGapMillis() < 1
                || features.renderGapMillis() > 60_000) {
            throw new IllegalArgumentException("超過の割合は1〜1000%、表示までの時間は1〜60000ms で指定してください");
        }
        if (features.maxUsers() != null && (features.maxUsers() < 1 || features.maxUsers() > 100_000)) {
            throw new IllegalArgumentException("最大ユーザー数の上限は1〜100000人で指定してください");
        }
        if (features.bouncePercent() < 1 || features.bouncePercent() > 99) {
            throw new IllegalArgumentException("基準の離脱率は1〜99%で指定してください");
        }
        if (outOfRange(features.visitorsPerHour()) || outOfRange(features.orderAmount())
                || features.buyPercent() != null && !(features.buyPercent() > 0 && features.buyPercent() <= 100)) {
            throw new IllegalArgumentException("訪問数と注文単価は1〜1億、購入率は0より大きく100%以下で指定してください");
        }
        if (!validIncreases(features.midIncreases())) {
            throw new IllegalArgumentException("増加率は0〜1000%で、時間が長いほど同じか大きい値にしてください");
        }
        if (features.allLeaveSeconds() < 4 || features.allLeaveSeconds() > 600) {
            throw new IllegalArgumentException("全員が離れる時間は4〜600秒で指定してください");
        }
        if (!"public".equals(features.lossTarget()) && !"internal".equals(features.lossTarget())) {
            throw new IllegalArgumentException("試算の対象は、一般向けか社内を選んでください");
        }
        if (outOfRange(features.operationsPerHour()) || outOfRange(features.hourlyCost())
                || !(features.baseSeconds() >= 0 && features.baseSeconds() <= 600)) {
            throw new IllegalArgumentException("操作回数と人件費は1〜1億、基準の時間は0〜600秒で指定してください");
        }
        store.put("features", "default", features);
    }

    private static boolean validIncreases(List<Double> values) {
        if (values.size() != Features.DEFAULT_MID_INCREASES.size()) {
            return false;
        }
        double previous = 0;
        for (Double value : values) {
            if (value == null || !(value >= previous && value <= 1000)) {
                return false;
            }
            previous = value;
        }
        return true;
    }
}
