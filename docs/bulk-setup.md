# 一括設定

**日本語** | [English](bulk-setup.en.md)

[← README に戻る](../README.md)

クラスタが多いときは、情報をスクリプトで集めて、「設定」→「一括設定」でまとめて登録できます。

## 用意するもの

- `oc` と Python 3（`--copy` は macOS の `pbcopy` を使います）
- 対象の各クラスタに `oc login` 済みの kubeconfig。クラスタごとに別のファイルにします
  （例: `KUBECONFIG=<保存先> oc login …`）
- 監視用アカウントを作る場合は、対象のプロジェクトで ServiceAccount・Role・RoleBinding を作れる権限

## 1. 設定ファイルを書く

例は [`examples/droneshop-setup.json`](../examples/droneshop-setup.json) です。ファイル内の相対パスは、設定ファイルの場所が基準です。

許可ホストには、プロジェクトの Route をすべて入れます。負荷をかけない画面などは、`excludeRoutes` に Route 名の一部を書くと外れます（例の設定ファイルでは `console`、`lakekeeper-ui`、`apicurioregistry`、`dataproducts-minio`）。クラスタごとにも書けます。Trino の接続先は外れません。

1 つのクラスタに A、B、C を Namespace で分けて置く構成 (`quarkusdroneshop-demo-a`、`-b`、`-c`) では、[`examples/droneshop-single-setup.json`](../examples/droneshop-single-setup.json) を使います。

```json
{
  "namespace": "quarkusdroneshop-demo",
  "clusters": [
    {
      "name": "A",
      "kubeconfig": "../kubeconfig-A",
      "exclude": ["pgo", "skupper-router"],
      "targets": [
        {"name": "web", "role": "app", "metricsPort": 8080}
      ]
    }
  ],
  "trino": [
    {"cluster": "A", "clientId": "openmetadata-trino", "clientSecret": "${secret.trino_a}"}
  ],
  "products": "droneshop-dataproducts.json"
}
```

| 項目 | 内容 |
|---|---|
| `namespace` | 監視するプロジェクト。クラスタごとに `namespace` か `namespaces`（複数）でも指定できます |
| `clusters[].name` | 画面に出るクラスタ名 |
| `clusters[].kubeconfig` | そのクラスタの kubeconfig の場所 |
| `clusters[].local` | Gangi が動いているクラスタは `true`（接続情報を登録しません） |
| `clusters[].targets` | 監視するものだけを書きます。省くと Deployment と StatefulSet の全部です。役割は `role`（app / db / load / other）、Quarkus の指標は `metricsPort`・`metricsPath` |
| `clusters[].exclude` | 監視から除く名前 |
| `clusters[].routes` | ドメインに登録する Route の名前。省くとプロジェクトの全部です |
| `excludeRoutes` | 名前にこの文字を含む Route は、ドメインに登録しません。クラスタごとにも書けます |
| `hosts` | 追加で登録するドメイン |
| `tokenDuration` | トークンの期限（省くと `720h`） |
| `trino[]` | サイトごとの接続先。`cluster` の Route（`route`、省くと `dataproducts-trino`）から URL を作ります。`site` を省くとクラスタ名です |
| `trino[].clientId`・`clientSecret` | 指定すると、Keycloak の Route（`keycloakNamespace`・`keycloakRoute`・`realm`、省くと `keycloak`・`keycloak`・`sso`）からトークンの取得元を作ります。秘密は `${secret.名前}` で書き、値は書きません |
| `trino[].url`・`tokenUrl` | Route から作らず、直接指定する場合 |
| `disks` | ディスクの監視。そのまま出力します |
| `products` | データプロダクトの定義ファイル |

## 2. 試しに集める（何も変えません）

```bash
script/collect-setup.py examples/droneshop-setup.json --no-token > setup.json
```

クラスタは読むだけです。画面の出力と `setup.json` で、件数、監視対象、ドメイン、Trino の接続先を確かめます。
「接続先が分からないので、含めません」と出たサイトは、Trino か Keycloak の Route がまだありません。
`setup.json` にトークンは入りませんが、クラスタの URL などが入るので、コミットしないでください。

## 3. 本番の収集

```bash
script/collect-setup.py examples/droneshop-setup.json --setup-account --copy
```

1 つのクラスタを Namespace で分けている構成では、1クラスタ用の設定ファイルを指定します（リポジトリの一番上で実行します）。

```bash
script/collect-setup.py examples/droneshop-single-setup.json --setup-account --copy
```

| 指定 | 動き |
|---|---|
| `--setup-account` | 各クラスタに監視用アカウント `gangi-monitor` を作ります（[`deploy/external-monitor.yaml`](../deploy/external-monitor.yaml)）。始める前に `yes` の入力を求めます |
| `--copy` | 結果をクリップボードに入れます。トークンを含む場合は必須で、画面やファイルには出しません |
| `--no-token` | トークンを作りません。登録済みで URL が同じクラスタは、前のトークンを使います |

読めないクラスタは飛ばして続け、最後に名前を出して、エラーで終わります。

## 4. 画面で登録する

1. 「設定」→「一括設定」の「ここに貼り付ける」に貼り付けます（ファイルを選ぶこともできます）。
2. 「内容を確認」で、追加と上書きの一覧を確かめます。
3. 新しいドメインがある場合は、許可を得た対象であることにチェックを入れて登録します。
4. Trino の秘密を使う場合は、環境変数 `GANGI_SECRET_<名前>`（例 `GANGI_SECRET_TRINO_A`）を設定して起動し直します。

クラスタを作り直したら、同じ手順で読み込み直します。同じ名前は上書きします。
