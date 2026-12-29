package io.quarkusdroneshop.gangi.domain.dataproduct;

import io.quarkusdroneshop.gangi.domain.settings.SecretReference;
/**
 * データプロダクトを読む Trino。site が空の接続先は、同じサイトの登録が無いデータプロダクトに使う。
 * tokenUrl があれば client credentials でトークンを取る。clientSecret と authorization は ${secret.名前} で書く。
 */
public record Trino(String site, String url, String user, String authorization, String tokenUrl, String clientId,
        String clientSecret) {
    public Trino {
        site = site == null ? "" : site.strip();
        url = url == null ? "" : url.strip();
        user = user == null ? "" : user.strip();
        authorization = authorization == null ? "" : authorization.strip();
        tokenUrl = tokenUrl == null ? "" : tokenUrl.strip();
        clientId = clientId == null ? "" : clientId.strip();
        clientSecret = clientSecret == null ? "" : clientSecret.strip();
    }

    /** 保存名。 */
    public String key() {
        return site.isEmpty() ? "default" : "site-" + site;
    }

    /** 接続先のドメイン以外を確かめる。 */
    public static void validate(Trino config) {
        if (!config.site().matches("[A-Za-z0-9\\-]{0,30}")) {
            throw new IllegalArgumentException("サイト名は英数字と - で30文字までです");
        }
        SecretReference.require(config.authorization());
        SecretReference.require(config.clientSecret());
        if (!config.tokenUrl().isEmpty() && (config.clientId().isEmpty() || config.clientSecret().isEmpty())) {
            throw new IllegalArgumentException("トークンの取得元を指定する場合は、クライアント ID と秘密の名前も入れてください");
        }
    }
}
