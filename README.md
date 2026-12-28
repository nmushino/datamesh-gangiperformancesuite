<p align="center">
  <img src="docs/banner.svg" alt="Gangi Performance Suite。DataMesh基盤で利用できる次世代ロードテストツール" width="100%">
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
| | 前回との比較、傾向の判断、測定環境の確認、AI評価 | [テスト](docs/testing.md#前回との比較と定期実行) |
| 監視 | 複数クラスタの Pod の CPU・メモリ・再起動、Quarkus の指標、ディスク（PVC） | [監視](docs/monitoring.md) |
| データメッシュ | データ到達時間・欠落・重複の確認、Trino でのデータプロダクト評価 | [データメッシュ](docs/data-mesh.md) |
| | 拠点ごとの到達時間、契約の検査、コンシューマーラグ、他ドメインへの影響、カタログへの反映 | [データメッシュ](docs/data-mesh.md#拠点ドメインをまたぐ確認) |
| 画面と設定 | ダッシュボード、通知、日英切り替え、ドメインの許可、一括設定、初期化 | [構築と運用](docs/setup.md)、[一括設定](docs/bulk-setup.md) |

## はじめる

必要なものは Podman だけです（macOS では、先に `podman machine start`）。

```bash
deploy/podman.sh up
```

画面は http://localhost:8089 、練習用のダミー店は http://localhost:8088 です。止めるときは `deploy/podman.sh down` です。
OpenShift で動かす手順、ログイン、環境変数は [構築と運用](docs/setup.md) を見てください。

## 使う順番

最初の画面（ロゴを押すと戻ります）はダッシュボードです。実行中の状況、最新の結果、快適に使える人数の推移を表示します。
ドメイン登録からテスト実行までの案内もここにあります。
ヘッダーのベルは、テストの実行、定期実行、新しいレポートを知らせます（画面を開いたブラウザごと。OS の通知は出しません）。

「ドメイン登録」→「シナリオ作成」（ドメインを選んで作る）→「テスト実行」。登録していないドメインのシナリオは保存できません。
`deploy/podman.sh up` の既定では、固定のドメインはありません。ダミー店を使うときも `localhost` を登録してください。

## 制限

- 負荷をかけるときはブラウザを動かさないため、JavaScript の実行や画面の描画の時間は測りません。
- 仮想ユーザ方式のため、対象が遅くなると送る件数も減ります。応答時間が悪化した領域の数値は、実際より良く出ることがあります。
- DB 接続数など CPU・メモリ以外の値の記録、到着率モード、負荷生成 Pod の分散は、まだありません。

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

## 参考リンク

### マニュアル

- [操作マニュアル（画面付き）](docs/manual/README.md)

### 関連リポジトリ

| リポジトリ | 内容 |
|---|---|
| [quarkusdroneshop](https://github.com/quarkusdroneshop) | 試験の対象にしているデモ（droneshop） |
| [quarkusdroneshop-ansible](https://github.com/quarkusdroneshop/quarkusdroneshop-ansible) | デモと Gangi を OpenShift に構築する手順 |
| [datamesh-dataproducts](https://github.com/nmushino/datamesh-dataproducts) | データプロダクトの定義 |
| [datamesh-console](https://github.com/nmushino/datamesh-console) | データメッシュの管理画面 |

### 使っている技術の公式ドキュメント

| 技術 | 使っている所 |
|---|---|
| [Quarkus](https://ja.quarkus.io/)、[Micrometer](https://quarkus.io/guides/telemetry-micrometer) | 本体、対象の指標 |
| [Playwright](https://playwright.dev/docs/intro)、[codegen](https://playwright.dev/docs/codegen)、[noVNC](https://novnc.com/info.html) | 画面操作の記録と実行 |
| [Podman](https://podman.io/docs)、[OpenShift](https://docs.redhat.com/en/documentation/openshift_container_platform) | 実行環境 |
| [Keycloak](https://www.keycloak.org/documentation) | ログイン |
| [Kubernetes のリソースメトリクス](https://kubernetes.io/docs/tasks/debug/debug-cluster/resource-metrics-pipeline/)、[Prometheus API](https://prometheus.io/docs/prometheus/latest/querying/api/) | Pod とディスクの監視 |
| [Trino](https://trino.io/docs/current/)、[OpenMetadata](https://docs.open-metadata.org/) | データプロダクトの評価とカタログ |
