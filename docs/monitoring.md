# 監視

**日本語** | [English](monitoring.en.md)

[← README に戻る](../README.md)

## Pod 監視の権限

監視される側のプロジェクトごとに、読み取り権限を与えます。gangi 自身を監視する場合は `gangi` にも適用します。

```bash
oc apply -n <監視するプロジェクト> -f deploy/monitor-rbac.yaml
```

「監視Pod」の画面で Deployment、StatefulSet、ラベルのいずれかで登録し、テスト設定で選びます。
値は `metrics.k8s.io`（`oc adm top pods` と同じもの）から10秒おきに読みます。クラスタ側の更新は数十秒おきです。
CPU やメモリの上限が無い Pod は、割合を出せないため使用量を表示し、原因の判定には使いません。

別クラスタを監視するときは、そのクラスタに読み取り専用のアカウントを作り、画面の「設定」で接続情報を登録します。

```bash
oc apply -f deploy/external-monitor.yaml
```

トークンなどの取り出し方は「設定」の画面に表示します。登録した内容はデータ用ボリュームに、持ち主だけが読めるファイルとして
保存します（暗号化はしません）。トークンは画面に返しません。期限が切れたら、同じ名前で入れ直してください。

手元で動かすときは、`oc proxy` を使い `GANGI_KUBE_URL=http://127.0.0.1:8001` を指定します。
`oc proxy` はログイン中の権限をそのまま手元に公開するので、使い終わったら止めてください。

画面は Keycloak のユーザーでログインします（手元の Podman では、ログインはありません）。

## Quarkus の指標

「監視Pod」で指標のポート（通常は 8080）を入れると、CPU とメモリに加えて、各 Pod の `/q/metrics` から
ヒープ使用量、GC の停止、スレッド数、サーバー側の件数と応答時間を記録します。対象には
`quarkus-micrometer-registry-prometheus` が必要です。クラスタ API の Pod プロキシを使うため、監視用のロールに
`pods/proxy` の `get` を足します（`deploy/monitor-rbac.yaml`、`deploy/external-monitor.yaml`）。
この権限は Pod のどのポートにも GET できるので、指標を使わないなら足さないでください。JMX は直接読みません。

### 手元で試す

`deploy/dummy.sh up quarkus` で、指標を公開するダミーの Quarkus アプリを同じ Pod に起動します。このアプリは
クラスタ API の代わりも返すので、次のように登録すると試せます。

1. 「設定」のクラスタに、名前 `demo`、API の URL `http://localhost:8091`、トークンは任意の文字（確認されません）を登録します。
2. 「監視Pod」で、クラスタ `demo`、プロジェクト `demo`、Deployment `quarkus-demo`、指標のポート `8091` を登録します。
3. 対象URL `http://localhost:8091`、パス `/work` のシナリオを実行します。

## DB の接続プール

指標を読んでいる Pod が接続プール（Agroal）の指標を出していれば、「評価判定」に次の値が出ます。対象アプリの
`application.properties` に次の設定が必要です。

```properties
quarkus.datasource.metrics.enabled=true
quarkus.datasource.jdbc.enable-metrics=true
```

| 項目 | 内容 |
|---|---|
| DB接続（使用中） | 貸し出し中の接続の数（全 Pod の合計） |
| DB接続の待ち | 接続が空くのを待っている処理の数（全 Pod の合計） |
| DB接続の取得時間 | 接続を1回取り出すのにかかった時間の平均 |

- 取得時間が平均 50 ms 以上になると、原因の見立てに「DB 接続が足りない可能性」を出します。
- 接続の上限は指標に出ないため、使用率は出しません。
- DB サーバー側の接続数（PostgreSQL の `pg_stat_activity` など）は読みません。

## ディスクの監視

「監視Pod」の画面で Prometheus の URL、プロジェクト、PVC 名の一部を登録し、テスト実行の画面で選びます。
PVC の使用率（`kubelet_volume_stats_*`）と、Pod ごとの読み書き量（`container_fs_*_bytes_total`）を 5 秒おきに読みます。
使用率の上限を指定すると、超えた場合や取得できない場合は不合格です。認証は `Bearer ${secret.名前}` の形で指定します。
OpenShift の thanos-querier と、クラスタの指標の有無は未確認です。ダミー店では `http://localhost:8088` を指定します。
