package io.quarkusdroneshop.gangi.infrastructure.web;

import java.util.List;
import io.quarkusdroneshop.gangi.domain.settings.SecretReference;
import io.quarkusdroneshop.gangi.infrastructure.external.AiReview;
import io.quarkusdroneshop.gangi.infrastructure.http.ScenarioClient;
import io.quarkusdroneshop.gangi.infrastructure.http.TargetGuard;
import io.quarkusdroneshop.gangi.infrastructure.persistence.Store;
import io.smallrye.common.annotation.Blocking;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/** AI評価の接続先の設定と、レポートの評価。 */
@Path("/api")
@Blocking
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class AiResource {
    @Inject
    Store store;

    @Inject
    ReportLibrary library;

    @Inject
    ReportResource reportApi;

    /** 設定画面の入力。apiKey は保存だけして、返さない。 */
    public record AiForm(String url, String model, String authorization, String provider, String apiKey) {
        AiReview.Config config() {
            return new AiReview.Config(url, model, authorization, provider);
        }

        String key() {
            return apiKey == null ? "" : apiKey.strip();
        }
    }

    /** 画面で登録した API キー。登録したときの URL と種類にだけ使う。 */
    public record AiKey(String url, String provider, String key) {
        boolean matches(AiReview.Config config) {
            return url.equals(config.url()) && provider.equals(config.provider());
        }
    }

    public record AiView(String url, String model, String authorization, String provider, boolean keySaved,
            boolean canSaveKey) {
    }

    /** 画面から API キーを登録できるか。手元（Podman）で起動するときだけ有効にする。 */
    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "gangi.ui-secrets", defaultValue = "false")
    boolean uiSecrets;

    @GET
    @Path("/ai")
    public AiView ai() {
        return view(aiConfig());
    }

    @PUT
    @Path("/ai")
    public AiView saveAi(AiForm form) {
        var config = form.config();
        if (config.url().isEmpty()) {
            store.delete("ai", "default");
            store.delete("aikey", "default");
            return view(config);
        }
        var key = checkedKey(form, config);
        checkAi(config, key);
        store.put("ai", "default", config);
        if (key.isEmpty()) {
            store.delete("aikey", "default");
        } else {
            store.put("aikey", "default", new AiKey(config.url(), config.provider(), key));
        }
        return view(config);
    }

    @POST
    @Path("/ai/check")
    public List<String> checkAiAccess(AiForm form) throws InterruptedException {
        var config = form.config();
        var key = checkedKey(form, config);
        checkAi(config, key);
        try (var http = ScenarioClient.newHttpClient()) {
            return AiReview.models(http, withKey(config, key));
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("AI に接続できません: " + e.getMessage());
        }
    }

    private AiReview.Config aiConfig() {
        return store.list("ai", AiReview.Config.class).stream().findFirst()
                .orElse(new AiReview.Config("", "", "", "openai"));
    }

    private AiView view(AiReview.Config config) {
        return new AiView(config.url(), config.model(), config.authorization(), config.provider(),
                !savedKey(config).isEmpty(), uiSecrets);
    }

    private String savedKey(AiReview.Config config) {
        if (!uiSecrets || !config.authorization().isEmpty()) {
            return "";
        }
        return store.list("aikey", AiKey.class).stream().filter(k -> k.matches(config)).map(AiKey::key).findFirst()
                .orElse("");
    }

    /** 入力されたキーがあればそれを、無ければ同じ接続先に保存してあるキーを使う。 */
    private String checkedKey(AiForm form, AiReview.Config config) {
        var key = form.key();
        if (key.isEmpty()) {
            return savedKey(config);
        }
        if (!uiSecrets) {
            throw new IllegalArgumentException("この環境では、画面から API キーを登録できません");
        }
        if (!config.authorization().isEmpty()) {
            throw new IllegalArgumentException("API キーと認証ヘッダーは、どちらか一方を指定してください");
        }
        // 改行などが混じると、エラーの文にキーが出ることがある
        if (!key.matches("[\\x21-\\x7e]{1,500}")) {
            throw new IllegalArgumentException("API キーに使えない文字があります");
        }
        return key;
    }

    private static AiReview.Config withKey(AiReview.Config config, String key) {
        if (key.isEmpty()) {
            return config;
        }
        return new AiReview.Config(config.url(), config.model(),
                config.provider().equals("claude") ? key : "Bearer " + key, config.provider());
    }

    private void checkAi(AiReview.Config config, String key) {
        if (config.model().isEmpty()) {
            throw new IllegalArgumentException("モデル名を指定してください");
        }
        SecretReference.require(config.authorization());
        if (config.provider().equals("claude") && config.authorization().isEmpty() && key.isEmpty()) {
            throw new IllegalArgumentException("Claude を使うには、API キーを指定してください");
        }
        // AI の接続先は負荷をかける相手ではないので、「ドメイン登録」は求めない
        TargetGuard.checkUrl(config.url());
    }

    /** send が false なら、AI に渡す内容を返すだけで何も送らない。 */
    public record AiRequest(boolean send) {
    }

    public record AiResponse(String input, AiReview.Result review) {
    }

    @GET
    @Path("/reports/{id}/ai")
    public AiResponse aiReview(@PathParam("id") String id) {
        library.find(id);
        return new AiResponse(null, store.list("aireviews", AiReview.Result.class).isEmpty() ? null : stored(id));
    }

    private AiReview.Result stored(String id) {
        try {
            return store.get("aireviews", id, AiReview.Result.class);
        } catch (NotFoundException e) {
            return null;
        }
    }

    @POST
    @Path("/reports/{id}/ai")
    public AiResponse evaluate(@PathParam("id") String id, AiRequest request) throws InterruptedException {
        var report = library.find(id);
        var input = AiReview.input(report, library.earlier(report).stream().findFirst().orElse(null),
                reportApi.history(id));
        if (!request.send()) {
            return new AiResponse(input, null);
        }
        var config = aiConfig();
        if (config.url().isEmpty()) {
            throw new IllegalArgumentException("「設定」で AI の接続先を登録してください");
        }
        var key = savedKey(config);
        checkAi(config, key);
        try (var http = ScenarioClient.newHttpClient()) {
            var result = AiReview.ask(http, withKey(config, key), input);
            store.put("aireviews", id, result);
            return new AiResponse(input, result);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("AI の評価に失敗しました: " + e.getMessage());
        }
    }
}
