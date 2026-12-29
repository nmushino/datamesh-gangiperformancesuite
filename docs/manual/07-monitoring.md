# 7. 監視とデータメッシュ

**日本語** | [English](07-monitoring.en.md)

[← レポート](06-report.md) ｜ [目次](README.md) ｜ [設定 →](08-settings.md)

## 監視する Pod を登録する

登録しておくと、テスト中の CPU、メモリ、再起動を記録します。先に、監視する権限が必要です
（[監視](../monitoring.md#pod-監視の権限)）。別のクラスタは、[設定](08-settings.md#監視するクラスタ) の「OpenShift クラスタを登録する」で登録します。

![監視Pod](images/pods.png)

1. クラスタ、プロジェクト、種類、名前、役割を入れます。
2. Quarkus アプリは「指標のポート」も入れると、ヒープ、GC、スレッドを記録します。
3. 「接続を確認」で Pod が見つかることを確かめ、「登録する」を押します。

テスト実行の画面で選ぶと、レポートに値が出ます。

![監視Pod の結果](images/report-pod.png)

画面の値は、ダミーの Quarkus アプリ（`deploy/dummy.sh up quarkus`）のものです。

## ディスクの監視

Prometheus から PVC の使用率と読み書き量を読みます。同じ「監視Pod」の画面の下で登録します。

![ディスクの監視](images/pods-disk.png)

## データの到達を確認する

応答が速くても、データが下流に届かないことがあります。シナリオの編集で、ステップの「データ到達の確認」を開き、
次を指定します。

| 項目 | ダミー店の例 |
|---|---|
| データプロダクト名 | orders |
| 確認する URL | `/api/orders/${orderId}` |
| 含まれていれば到着とする文字 | `ready` |
| 基準 | p95 5秒以内、欠落 0% |

レポートに到達時間、欠落、重複が出ます。基準を満たさなければ不合格です。

![データの到達目標](images/report-slo.png)

## コンシューマーラグ

Kafka のラグは、[テスト実行の画面](05-test.md#コンシューマーラグ任意) でクラスタごとに指定します。結果は
[レポート](06-report.md#データの到達とコンシューマーラグ) に出ます。

## データプロダクトの評価（Trino）

「監視Pod」の画面で Trino の接続先を保存し、定義ファイル（例: [`examples/droneshop-dataproducts.json`](../../examples/droneshop-dataproducts.json)）から
データプロダクトを登録します。テスト実行の画面で選ぶと、表の列、増えた件数、遅れ、重複、欠落を調べます。

![データプロダクトの登録](images/pods-trino.png)

詳しくは [データメッシュ](../data-mesh.md) を見てください。

---

[← レポート](06-report.md) ｜ [目次](README.md) ｜ [設定 →](08-settings.md)
