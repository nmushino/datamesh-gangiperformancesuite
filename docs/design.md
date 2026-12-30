[English](design.en.md)

# 設計と品質の検査

## パッケージ設計

`io.quarkusdroneshop.gangi` の下を、ドメイン層とインフラ層に分けています（quarkusdroneshop-counter と同じ考え方）。

| パッケージ | 受け持つもの |
|---|---|
| `domain.scenario` | シナリオ、ステップ、値の引き継ぎ、CSV、シナリオの統合 |
| `domain.load` | テストの条件、人数の段、限界の探し方、応答時間の集計 |
| `domain.monitoring` | 監視の対象と結果（Pod、ディスク、ラグ、画面の表示時間） |
| `domain.dataproduct` | データプロダクトの定義と評価、契約の検査、取り込み |
| `domain.report` | レポート、合否と限界値の判定、傾向 |
| `domain.settings` | 機能の設定、秘密の値の参照の規則 |
| `infrastructure.web` | 画面と API、認証 |
| `infrastructure.run` | テストの実行、定期実行、他ドメインへの影響の確認 |
| `infrastructure.http` | 負荷を送る HTTP クライアント、送ってよい宛先の確認、プレビュー、到達の確認 |
| `infrastructure.monitoring` | クラスタ、Prometheus、Kafka Exporter、ブラウザなどからの読み取り |
| `infrastructure.external` | AI、OpenMetadata、Trino、記録用ブラウザ |
| `infrastructure.persistence` | JSON ファイルへの保存 |
| `infrastructure.interchange` | HAR の取り込み、レポートの書き出し |

### 司令役と負荷エージェント

負荷を複数の Pod で出す場合は、同じアプリを2つの役割で動かします（`GANGI_ROLE`）。

| クラス（`infrastructure.run`） | 受け持つこと |
|---|---|
| `LoadRun` | 人数の段、限界の探索、監視、レポート（司令役） |
| `LoadGenerator` | 仮想ユーザーを動かす |
| `Tally` | 結果を区間ごとに集計する。差分を取り出し、足し合わせる |
| `RemoteLoad` / `WorkerService` | 指示と結果のやり取り（司令役 / 負荷エージェント） |

司令役は0.2秒ごとに今の区間と人数を指示し、負荷エージェントは前回からの差分を返します。応答時間は分布（HdrHistogram）のまま
送るので、p95 などは全体の分布から計算します。仮想ユーザーの番号は Pod の間で重ならないように分けるので、CSV の行も
重なりません。合否の判定は `domain.report.Judge` で行います。

依存の向きは、次の規則を `ArchitectureTest`（ArchUnit）で確かめています。

- ドメイン層は、インフラ層、Jakarta、Quarkus、通信、ファイルに依存しない
- すべてのクラスは、ドメイン層かインフラ層に置く
- API（`*Resource`）は `infrastructure.web` に置き、他のパッケージからは使わない
- パッケージの間に循環する依存がない

テストの実行（`infrastructure.run`）は、監視や HTTP の実装を直接使います。間にインターフェースは置いていません。

## 品質の検査

```bash
script/quality.sh
```

結果は `target/test-report/index.html` にまとまります。`mvn`、`python3`、`podman`、`semgrep`、`gitleaks`、`trivy`、`wapiti` を使います。

| 検査 | 道具 |
|---|---|
| テストとカバレッジ | JUnit、ArchUnit、JaCoCo |
| 静的検査 | Checkstyle（`checkstyle.xml`）、PMD（`pmd-ruleset.xml`）、SpotBugs と FindSecBugs（除外と理由は `spotbugs-exclude.xml`） |
| セキュリティ（コード） | Semgrep、gitleaks |
| 脆弱性（依存ライブラリ） | Trivy |
| 動的試験 | Wapiti。データが空の一時環境に対して実行し、終わったら消します。SSRF や XXE の検査は、外部のサーバーと通信するので入れていません |
