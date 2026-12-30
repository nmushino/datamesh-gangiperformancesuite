<p align="center">
  <img src="docs/banner.svg" alt="Gangi Performance Suite。DataMesh基盤で利用できる次世代ロードテストツール" width="100%">
</p>

<p align="right">

**日本語** | [English](README.en.md)

</p>

仮想ユーザーを段階的（ランダムな幅）に増やし、どこまで耐えられるかをレポートする Quarkus 製の負荷テストツール。
自分が管理している、または許可を得た環境にだけ使ってください。

## なぜ作ったか

データメッシュでは、画面が速く応答するかだけでは足りません。**注文が増えても、データが欠けず、重複せず、
決めた時間内に下流へ届くか**まで確かめる必要があります。これを標準で確かめられる負荷テストツールが
見当たらなかったため、次を重視して作りました。

- データプロダクトと、拠点をまたぐ構成まで評価する
- Podman でも OpenShift でも同じように動く
- 負荷と監視を1つのレポートで見る
- スクリプトを書かずに、画面でシナリオを作る
- だれが見ても同じ判断ができ、定期的に繰り返せる

詳しくは [なぜ作ったか](docs/why.md) を見てください。

## 機能一覧

| 分類 | 機能 | 詳細 |
|---|---|---|
| シナリオ作成 | 画面操作の記録、HAR の取り込み（静的ファイルの除外、認証情報の伏せ字、トークンと hidden の値の引き継ぎ） | [シナリオ](docs/scenarios.md) |
| | ステップ編集、CSV データとひな形、`${secret.名前}`、シンキング時間、書き出しと取り込み | [シナリオ](docs/scenarios.md#csv-のひな形) |
| | プレビュー（1行ずつ・順に実行、ブラウザ画面で実行、結果の保存） | [プレビュー](docs/scenarios.md#プレビュー) |
| テスト実行 | 性能・限界・耐久テスト、段階負荷、実行中の人数変更と停止、エラー率10%超で自動停止 | [テスト](docs/testing.md#テストの種類) |
| | 限界値の絞り込み、繰り返し測定、持続確認 | [限界を探す](docs/testing.md#限界を探す) |
| | 複数シナリオの混合、完了時間の指定、定期実行 | [テスト](docs/testing.md#複数のシナリオを混ぜる) |
| レポート | 合否判定、快適に使える人数、限界の原因の見立て、CSV / HTML / JUnit | [テスト](docs/testing.md) |
| | 画面の表示時間（JavaScript の実行と描画を含む。測ると表示時間で判定） | [テスト](docs/testing.md#画面の表示時間) |
| | 前回との比較、傾向の判断、測定環境の確認、AI評価 | [テスト](docs/testing.md#前回との比較と定期実行) |
| 監視 | 複数クラスタの Pod の CPU・メモリ・再起動、Quarkus の指標、ディスク（PVC） | [監視](docs/monitoring.md) |
| データメッシュ | データ到達時間・欠落・重複の確認、Trino でのデータプロダクト評価 | [データメッシュ](docs/data-mesh.md) |
| | 拠点ごとの到達時間、契約の検査、コンシューマーラグ、他ドメインへの影響、カタログへの反映 | [データメッシュ](docs/data-mesh.md#拠点ドメインをまたぐ確認) |
| 画面と設定 | ダッシュボード、通知、日英切り替え、ドメインの許可、一括設定、初期化 | [構築と運用](docs/setup.md)、[一括設定](docs/bulk-setup.md) |

## 前提となるツールと環境

| 使う機能 | 必要なもの |
|---|---|
| 手元で動かす | Podman（macOS は `podman machine`）。ビルドもコンテナの中で行うので、Java のインストールは不要 |
| OpenShift で動かす | `oc`、ログイン用の Keycloak |
| 画面操作の記録、画面の表示時間の測定 | 記録用ブラウザのコンテナ（`recorder/`、Playwright 1.66.1） |
| Pod の監視 | 対象クラスタの API の URL とトークン（[権限](docs/monitoring.md#pod-監視の権限)） |
| Quarkus の指標、DB の接続プール | 対象アプリの `quarkus-micrometer-registry-prometheus`（[監視](docs/monitoring.md#quarkus-の指標)） |
| データ到達の確認 | 注文番号などを指定すると状態が返る、利用側の API |
| データプロダクトの評価 | Trino、client credentials で使えるクライアント（Keycloak など）、定義ファイル |
| まとめて登録（`script/collect-setup.py`） | Python 3、`oc`、各クラスタの kubeconfig（[一括設定](docs/bulk-setup.md)） |
| 開発（コンテナを使わない起動） | Java 21、Maven（Quarkus 4.0.1） |

確認した環境と負荷の限界は、[負荷生成の限界の目安](docs/testing.md#負荷生成の限界の目安)を見てください。

## データプロダクトに適用するアーキテクチャ

評価の対象は、ドメインをまたぐデータ連携をデータプロダクト経由にする構成です（droneshop の例）。

```mermaid
flowchart LR
  G[Gangi] -->|注文などの負荷| W[ドメインのサービス]
  W --> K[Kafka<br/>生イベント]
  K --> F[Flink<br/>正規化・集計・結合]
  F --> P[Kafka<br/>データプロダクト]
  F --> I[(Iceberg<br/>テーブル)]
  I --> T[Trino<br/>dataproducts.*]
  G -.->|表の件数・遅れ・重複・欠落| T
  P --> C[利用側の API]
  G -.->|到達時間| C
  S[Apicurio<br/>スキーマ] --- P
```

| 方針 | 内容 |
|---|---|
| ドメインをまたぐ連携 | データプロダクトを経由し、他のドメインのトピックや DB を直接読まない |
| 生成 | Flink がドメインのイベントから作り、Kafka のトピックと Iceberg のテーブルに出す |
| 公開 | 利用側は Trino の `dataproducts.*` を読む |
| スキーマ | Apicurio Registry で管理し、後方互換を保つ |
| 拠点 | 拠点（A・B・C）ごとに Trino を登録し、定義の `site` と同じ接続先で読む |

- Gangi が直接読むのは、Trino、利用側の API、コンシューマーラグです。Kafka のメッセージは直接読みません。
- 対象のデータプロダクトは、[定義ファイル](examples/droneshop-dataproducts.json)で指定します。評価の項目は[データメッシュ](docs/data-mesh.md)を見てください。
- 練習用のダミー店には Trino が無いので、確認できるのはデータの到達だけです。
- 定義ファイルと Trino の読み取りは、実際のクラスタではまだ確認していません。

## はじめる

必要なものは Podman だけです（macOS では、先に `podman machine start`）。

```bash
deploy/podman.sh up
```

画面は http://localhost:8089 です。止めるときは `deploy/podman.sh down` です。
練習用の[ダミーアプリ](docs/setup.md#ダミーアプリ)は、指定したときだけ起動します（`GANGI_DUMMIES=shop deploy/podman.sh up` で、ダミー店が http://localhost:8088 ）。
OpenShift で動かす手順、ログイン、環境変数は [構築と運用](docs/setup.md) を見てください。

### ダミーアプリ

手元で試すためのアプリが4つあります。使うものを `GANGI_DUMMIES` で選びます（`shop,kafka` のように複数、`all` は全部）。
起動した後から足すときは `deploy/dummy.sh up <名前>`、止めるときは `deploy/dummy.sh down <名前>` です。
ブラウザから開く `shop`・`keycloak`・`kafka` は、`podman.sh up` のときに選んでおいてください。

| 名前 | URL | できること | 試す材料 |
|---|---|---|---|
| `shop` | http://localhost:8088 | 練習用のダミー店。注文して注文の状況を見ます。`/admin` で処理時間、同時処理数、失敗の割合を変えられます。データ到達の確認、契約の検査、カタログ反映、AI評価の接続を試すための代わりの API もあります | 「テンプレートから作る」の droneshop の例 |
| `quarkus` | http://localhost:8091（Pod の中だけ） | 指標（`/q/metrics`）を出す Quarkus アプリ。クラスタ API の代わりも返すので、Pod 監視を [試せます](docs/monitoring.md#quarkus-の指標) | 対象 `/work` |
| `keycloak` | http://localhost:8180 | ログインを含むシナリオを試す Keycloak（ダミー店も起動します）。利用者は [realm.json](dummy/keycloak/realm.json) にあります | [ログイン画面](examples/keycloak-login.json)・[トークン](examples/keycloak-token.json) |
| `kafka` | http://localhost:8092 | 注文を Kafka に流すアプリ。コンシューマーラグとデータの到達を試します。`/admin?delayMs=100` で遅れ、`dropPercent=5` で欠落を作れます（[手順](docs/data-mesh.md#kafka-のダミーアプリで試す)） | [注文 API](examples/kafka-orders.json)・[画面操作](examples/kafka-orders-screen.json) |

Keycloak はメモリを 1GB まで、Kafka は 2 つのコンテナで 1.5GB まで使います。OpenShift にはダミーアプリを作りません。

## 使う順番

最初の画面（ロゴを押すと戻ります）はダッシュボードです。実行中の状況、最新の結果、快適に使える人数の推移を表示します。
ドメイン登録からテスト実行までの案内もここにあります。
ヘッダーのベルは、定期実行の開始と結果、そのレポートを知らせます。手動で実行したテストは知らせません（画面を開いたブラウザごと。OS の通知は出しません）。

「ドメイン登録」→「シナリオ作成」（ドメインを選んで作る）→「テスト実行」。登録していないドメインのシナリオは保存できません。
`deploy/podman.sh up` の既定では、固定のドメインはありません。ダミー店を使うときも `localhost` を登録してください。
Keycloak でログインする対象の書き方は、[Keycloak でログインする](docs/scenarios.md#keycloak-でログインする) にあります。

## 制限

- 負荷は HTTP の再生です。JavaScript の実行や画面の描画の時間は、指定した場合に1人分をブラウザで動かして[測ります](docs/testing.md#画面の表示時間)。測ったテストは、表示時間で合否を判定します。
- 仮想ユーザ方式のため、対象が遅くなると送る件数も減ります。応答時間が悪化した領域の数値は、実際より良く出ることがあり、評価しないことをお勧めします。
- DB の接続プールは、Quarkus（Agroal）の指標を出すアプリだけ[記録します](docs/monitoring.md#db-の接続プール)。
- 負荷を出す Pod が1つの場合、推定の限界は約49,000仮想ユーザーで、安定して流す目安は4万人までです（[条件](docs/testing.md#負荷生成の限界の目安)）。OpenShift では[負荷エージェント](docs/setup.md#負荷エージェントを使うopenshift)を足して分けられますが、何人まで増やせるかは測っていません。

## ドキュメント

画面を見ながら操作する場合は、**[操作マニュアル](docs/manual/README.md)** を見てください。

| 章 | 内容 |
|---|---|
| [なぜ作ったか](docs/why.md) | 作成の理由 |
| [構築と運用](docs/setup.md) | Podman・OpenShift の構築、開発用の起動、初期化、表示言語 |
| [シナリオの作成と確認](docs/scenarios.md) | 記録、HAR、CSV、プレビュー、書き出し |
| [テストの実行とレポート](docs/testing.md) | テストの種類、限界を探す、定期実行、比較、AI評価 |
| [監視](docs/monitoring.md) | Pod 監視の権限、Quarkus の指標、ディスク |
| [データメッシュ](docs/data-mesh.md) | 到達の確認、拠点をまたぐ確認、Trino での評価 |
| [一括設定](docs/bulk-setup.md) | クラスタが多いときの登録 |
| [設計と品質の検査](docs/design.md) | パッケージ設計、テスト、静的検査、セキュリティの検査 |

## 参考リンク

### マニュアル

- [操作マニュアル（画面付き）](docs/manual/README.md)

### 使っている技術の公式ドキュメント

| 技術 | 使っている所 |
|---|---|
| [Quarkus](https://ja.quarkus.io/)、[Micrometer](https://quarkus.io/guides/telemetry-micrometer) | 本体、対象の指標 |
| [Playwright](https://playwright.dev/docs/intro)、[codegen](https://playwright.dev/docs/codegen)、[noVNC](https://novnc.com/info.html) | 画面操作の記録と実行 |
| [Podman](https://podman.io/docs)、[OpenShift](https://docs.redhat.com/en/documentation/openshift_container_platform) | 実行環境 |
| [Keycloak](https://www.keycloak.org/documentation) | ログイン |
| [Kubernetes のリソースメトリクス](https://kubernetes.io/docs/tasks/debug/debug-cluster/resource-metrics-pipeline/)、[Prometheus API](https://prometheus.io/docs/prometheus/latest/querying/api/) | Pod とディスクの監視 |
| [Trino](https://trino.io/docs/current/)、[OpenMetadata](https://docs.open-metadata.org/) | データプロダクトの評価とカタログ |
