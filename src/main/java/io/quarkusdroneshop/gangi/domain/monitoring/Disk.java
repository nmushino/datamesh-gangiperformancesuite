package io.quarkusdroneshop.gangi.domain.monitoring;

import io.quarkusdroneshop.gangi.domain.settings.SecretReference;
/**
 * ディスクの監視先。url は Prometheus（/api/v1/query を付けて問い合わせる）。
 * claim は PVC 名の一部（空なら全部）。authorization は ${secret.名前} で書く。
 */
public record Disk(String id, String name, String url, String namespace, String claim, String authorization,
        Double maxUsedPercent) {
    public Disk {
        claim = claim == null ? "" : claim.strip();
        authorization = authorization == null ? "" : authorization.strip();
    }

    /** 入力の形を確かめる。接続先のドメインは別に確かめる。 */
    public static void validate(Disk d) {
        if (d.name() == null || d.name().isBlank() || d.url() == null || d.namespace() == null
                || !d.namespace().strip().matches("[a-z0-9]+(-+[a-z0-9]+)*")
                || !d.claim().matches("[A-Za-z0-9._-]*")) {
            throw new IllegalArgumentException("名前、URL、プロジェクト名（英小文字・数字・-）、PVC名（英数字・. _ -）を確認してください");
        }
        SecretReference.require(d.authorization());
    }
}
