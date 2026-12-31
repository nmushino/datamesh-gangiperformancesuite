# 構築と運用

**日本語** | [English](setup.en.md)

[← README に戻る](../README.md)

## 前提

| 使う機能 | 必要なもの |
|---|---|
| 手元で動かす | Podman |
| OpenShift で動かす | `oc` と、ログイン用の Keycloak |
| 画面操作を記録してシナリオを作る | Playwright。記録用ブラウザ（`recorder/`）のコンテナに入っているので、インストールは不要 |
| 自分の端末で記録して HAR を取り込む | Node.js と Playwright（`npx playwright codegen --save-har`） |

負荷をかけるときは Playwright を使いません。ブラウザを動かさず、記録した HTTP の通信を再生します。
画面の表示時間は、指定したテストだけ[記録用ブラウザで測ります](testing.md#画面の表示時間)。HAR は、ほかの方法で取得したものも取り込めます。

## 構築方法

同じアプリを、手元の Podman と OpenShift のどちらでも動かせます。

| | Podman | OpenShift |
|---|---|---|
| 向いている使い方 | シナリオ作り、小さな確認、手元だけの対象 | 本番に近い負荷試験、チームでの利用 |
| ログイン | なし（手元からだけ開ける）。`GANGI_PASSWORD` で Basic 認証 | Keycloak |
| 画面の URL | http://localhost:8089 | Route のホスト |
| データの保存先 | ボリューム `gangi-data` | PVC `gangi-data`（1Gi） |
| Pod の監視 | 「設定」でクラスタを登録 | 同じクラスタは権限を付けるだけ。別クラスタは「設定」で登録 |

Pod を監視する権限の付け方は、[監視](monitoring.md#pod-監視の権限)を見てください。

### Podman で構築する

必要なものは Podman だけです。macOS では、先に `podman machine start` を実行してください。
リポジトリを取得した場所で、次を実行します。

```bash
deploy/podman.sh up
```

本体と記録用ブラウザをビルドして、1 つの Pod で起動します（練習用の[ダミーアプリ](#ダミーアプリ)は、指定したときだけ）。
画面は http://localhost:8089 です。初回はイメージの取得とビルドに時間がかかります。
更新するときも同じコマンドです。止めるときは次を実行します。データは残ります。

```bash
deploy/podman.sh down
```

| 環境変数 | 内容 |
|---|---|
| `GANGI_ALLOWED_HOSTS` | 負荷をかけてよいホスト（カンマ区切り）。指定した分は固定で、画面から削除できません。ほかは「ドメイン登録」画面で登録します |
| `GANGI_PASSWORD` | 設定すると Basic 認証（ユーザー名 `gangi`） |
| `GANGI_PORT`・`GANGI_DUMMY_PORT` | 手元のポート（既定 8089・8088） |
| `GANGI_SECRET_<名前>` | シナリオや接続先の `${secret.名前}` で読む秘密の値 |

### OpenShift で構築する

`oc` でログインし、ログインに使う Keycloak を用意してください。負荷をかける対象とは、別のクラスタか別のノードに置くのがおすすめです。

**1. プロジェクトを作る**

```bash
oc new-project gangi
```

**2. Keycloak のクライアントと Secret を作る**

Keycloak にクライアント `gangi`（confidential、リダイレクト先 `https://<Route のホスト>/*`）を作り、接続情報を
Secret `gangi-oidc` に入れます。Secret が無いと起動しません。`GANGI_OIDC_ROLE` を足すと、そのレルムロールを持つ人だけが使えます。
別のクライアント名にする場合は `GANGI_OIDC_CLIENT_ID` を足します。

```bash
oc create secret generic gangi-oidc --from-literal=GANGI_OIDC_ISSUER=https://<Keycloak>/realms/<レルム> --from-literal=GANGI_OIDC_CLIENT_SECRET='<クライアントの秘密の値>'
```

シナリオや接続先で `${secret.名前}` を使う場合は、Secret `gangi-scenario` に `GANGI_SECRET_<名前>` の形で入れます（任意）。

**3. 定義を適用する**

[`deploy/openshift.yaml`](../deploy/openshift.yaml) の ConfigMap `gangi` の `GANGI_ALLOWED_HOSTS` を、対象の環境に書き換えてから適用します。

```bash
oc apply -f deploy/openshift.yaml
```

**4. 起動を確認する**

イメージはクラスタではビルドせず、quay.io の公開リポジトリから取得します。

| イメージ | 中身 |
|---|---|
| `quay.io/nmushino/gangi` | 本体（負荷エージェントも同じ） |
| `quay.io/nmushino/gangi-recorder` | 記録用ブラウザ（約 3GB） |

定義ではタグ `latest` を使います。版を固定する場合は、`deploy/openshift.yaml` のタグを書き換えます（`0.3.0` など）。
`latest` のまま新しい版に入れ替えるには、`oc rollout restart deployment/gangi` を実行します。画面の URL は次で確認します。

```bash
oc get route gangi -o jsonpath='{.spec.host}'
```

quarkusdroneshop-ansible を使う場合は、`gangi` ステージがこの設定を自動で行います。版は `GANGI_VERSION` で指定します（既定は `latest`）。

#### イメージの公開

手元の Podman でビルドして、quay.io に上げます。OpenShift に合わせて amd64 向けに作ります。

最初に一度、quay.io にリポジトリ `gangi` と `gangi-recorder`（公開）を作り、書き込みできるアカウントでログインします。

```bash
podman login quay.io
```

版を指定して実行します。

```bash
deploy/push-images.sh 0.3.0
```

| 指定 | 上がるタグ |
|---|---|
| `0.3.0` のように数字で始まる | `0.3.0` と `latest` |
| `dev` のようにそれ以外 | その名前だけ |

`--no-push` を付けると、ビルドだけ行います。Apple シリコンの Mac では、記録用ブラウザはエミュレーションで作るため時間がかかります。

### 負荷エージェントを使う（OpenShift）

1つの Pod で出せる人数では足りない場合は、負荷を出すだけの Pod（負荷エージェント）を足せます。画面、判定、監視は、今までどおり
`gangi` の Pod（司令役）が受け持ちます。

**1. トークンを作る**

司令役と負荷エージェントが同じ値を使います。

```bash
oc create secret generic gangi-worker --from-literal=GANGI_WORKER_TOKEN="$(openssl rand -hex 32)"
```

**2. 定義を適用して、司令役を再起動する**

```bash
oc apply -f deploy/openshift-workers.yaml
```

```bash
oc rollout restart deployment/gangi
```

台数は、画面の「設定」の「負荷エージェント」か、`oc scale deployment/gangi-worker --replicas=4` で変えます（1〜20台。画面からは
テストの実行中は変えられません）。定義を `oc apply` し直すと、ファイルの台数（2）に戻ります。司令役はテストの開始時に、準備のできた Pod を数えて使います
（台数は `gangi` のログに出ます）。テストの実行中は、台数を変えないでください。

- 負荷エージェントには、司令役の Pod からだけ接続できます（NetworkPolicy）。
- 実行中に負荷エージェントと通信できなくなると、テストを止めて結果を無効にします。司令役の指示が10秒とぎれた負荷エージェントは、自分で止まります。
- シナリオの `${secret.名前}` は負荷エージェントが読むので、Secret `gangi-scenario` に入れます。
- 対象への送信元は、負荷エージェントの Pod になります。対象側の接続の許可や流量の制限を確かめてください。

元の1つの Pod に戻すには、次を実行します。

```bash
oc delete -f deploy/openshift-workers.yaml
```

```bash
oc rollout restart deployment/gangi
```

OpenShift 以外では、負荷エージェントを `GANGI_ROLE=worker` で起動し、司令役の `GANGI_WORKERS` に URL をカンマ区切りで並べます。
`GANGI_WORKER_TOKEN` はどちらにも同じ値を指定します。

### 開発用に直接動かす

Java 21 と Maven がある環境では、コンテナを使わずに起動できます。画面操作の記録には、記録用ブラウザのコンテナが必要です。

```bash
mvn quarkus:dev
```

http://localhost:8089 を開き、「テンプレートから作る」で「droneshop の例」の「シナリオを作る」を押すか、HAR を取り込みます。自分の端末で HAR を作る場合は、次のとおりです。

```bash
npx playwright codegen --save-har=order.har http://localhost:8080
```

送信できるホストは、`GANGI_ALLOWED_HOSTS`（固定分）と「ドメイン登録」画面で登録したドメインです。

## ダミーアプリ

手元で試すための環境です。既定では起動しません。使うものを `GANGI_DUMMIES` で選びます（`shop,quarkus` のように複数、`all` は全部）。

| 名前 | 内容 | URL | フォルダ |
|---|---|---|---|
| `shop` | 練習用のダミー店 | http://localhost:8088 | `dummy/shop/` |
| `quarkus` | [Quarkus の指標](monitoring.md#quarkus-の指標)を出すアプリ | http://localhost:8091（Pod の中だけ） | `dummy/quarkus/` |
| `keycloak` | [Keycloak のログイン](scenarios.md#keycloak-でログインする)を試す（ダミー店も起動） | http://localhost:8180 | `dummy/keycloak/` |
| `kafka` | [Kafka を通る注文](data-mesh.md#kafka-のダミーアプリで試す)のラグと到達を試す | http://localhost:8092 | `dummy/kafka/` |

```bash
GANGI_DUMMIES=shop,keycloak deploy/podman.sh up
```

毎回指定しない場合は、`deploy/local.env.example` を `deploy/local.env` にコピーして書きます。
起動した後で足すときは `deploy/dummy.sh up quarkus`、止めるときは `deploy/dummy.sh down keycloak` です。
ただし、手元のブラウザから開くポート（8088、8180、8092）は、`podman.sh up` で選んだ分だけです。

ダミー店の `/admin` で、処理時間、同時処理数、失敗の割合を変えられます。
Keycloak はメモリを 1GB まで、Kafka は 2 つのコンテナで 1.5GB まで使います。負荷の限界を測るときは止めてください。OpenShift にはダミーアプリを作りません。

## 初期化

「設定」の一番下の「初期化する」で、登録と結果をまとめて消せます。元に戻せないため、残したいシナリオは先に書き出してください。

- 消えるもの: ドメイン、シナリオ（引き継ぎの候補を含む）、監視Pod、ディスク監視、データプロダクト、レポート（AI評価の結果を含む）、定期実行
- 残るもの: 監視するクラスタ、Trino と AI評価の接続先、起動時に指定したドメイン（`GANGI_ALLOWED_HOSTS`）
- テストの実行中は使えません

## 表示言語

ヘッダの JA / EN で切り替えます。選んだ言語はブラウザに保存します。
英語の文言は `src/main/resources/META-INF/resources/i18n-en.js` の「日本語 → 英語」の対応です。画面の文言を足したら、ここにも足します。
書き出すファイル（HTML / CSV / JUnit）と AI 評価の文章は日本語のままです。
