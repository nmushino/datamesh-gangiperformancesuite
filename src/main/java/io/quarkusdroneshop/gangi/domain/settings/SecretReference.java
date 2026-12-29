package io.quarkusdroneshop.gangi.domain.settings;

/** 認証の値は設定に直接書かせず、秘密の参照だけを受け付ける。 */
public final class SecretReference {
    private SecretReference() {
    }

    public static void require(String value) {
        if (value != null && !value.isBlank() && !value.contains("${secret.")) {
            throw new IllegalArgumentException("認証の値は直接書かず、${secret.名前}（環境変数 GANGI_SECRET_名前）で指定してください");
        }
    }
}
