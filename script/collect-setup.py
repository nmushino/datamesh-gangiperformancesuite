#!/usr/bin/env python3
"""クラスタから情報を集めて、Gangi の「設定」→「一括設定」に読み込む JSON を作る。

  script/collect-setup.py examples/droneshop-setup.json --setup-account --copy
      監視用アカウントを作り (yes の入力を求める)、トークンを含む JSON をクリップボードに入れる
  script/collect-setup.py examples/droneshop-setup.json --no-token > setup.json
      トークンを含めない。登録済みで URL が同じクラスタは、前のトークンが使われる

トークンを含む JSON は、ファイルや画面には出さない (--copy が必要)。
"""
import argparse
import base64
import json
import os
import subprocess
import sys
from pathlib import Path

LOCAL = "このクラスタ"
ACCOUNT = "gangi-monitor"
MONITOR_YAML = Path(__file__).resolve().parent.parent / "deploy" / "external-monitor.yaml"


class OcError(Exception):
    pass


def oc(kubeconfig, *args, stdin=None):
    env = dict(os.environ, KUBECONFIG=str(kubeconfig))
    try:
        done = subprocess.run(["oc", *args, "--request-timeout=20s"], env=env, input=stdin,
                              capture_output=True, text=True, timeout=60)
    except subprocess.TimeoutExpired:
        raise OcError("時間内に応答がありません")
    if done.returncode != 0:
        lines = done.stderr.strip().splitlines()
        raise OcError(lines[-1] if lines else "oc が失敗しました")
    return done.stdout


def namespaces(cluster, spec):
    return cluster.get("namespaces") or [cluster.get("namespace") or spec["namespace"]]


def account_yaml(namespace, proxy):
    """監視用アカウントの定義。Quarkus の指標を読まないなら、pods/proxy の権限を外す。"""
    text = MONITOR_YAML.read_text(encoding="utf-8").replace("quarkusdroneshop-demo", namespace)
    if not proxy:
        start = text.index("  # Quarkus の指標")
        text = text[:start] + text[text.index("---", start):]
    return text


def workloads(kubeconfig, cluster_name, namespace, cluster):
    """監視対象。targets の指定があればその分、無ければ全部の Deployment と StatefulSet。"""
    found = json.loads(oc(kubeconfig, "get", "deployment,statefulset", "-n", namespace, "-o", "json"))["items"]
    given = {t["name"]: t for t in cluster.get("targets", []) if t.get("namespace", namespace) == namespace}
    out = []
    for item in found:
        name, kind = item["metadata"]["name"], item["kind"]
        if name in cluster.get("exclude", []) or ("targets" in cluster and name not in given):
            continue
        t = given.get(name, {})
        target = {"cluster": cluster_name, "namespace": namespace, "kind": kind, "name": name,
                  "role": t.get("role", "db" if kind == "StatefulSet" else "app")}
        if t.get("metricsPort"):
            target["metricsPort"] = t["metricsPort"]
            target["metricsPath"] = t.get("metricsPath", "")
        out.append(target)
    missing = set(given) - {t["name"] for t in out}
    if missing:
        print(f"  見つからない監視対象 ({namespace}): {', '.join(sorted(missing))}", file=sys.stderr)
    return out


def route_hosts(kubeconfig, namespace, only, exclude=()):
    """exclude は、名前に含まれていれば外す文字。自動で付く名前（…-ingress-xxxxx）もあるので、一部の一致で見る。"""
    found = json.loads(oc(kubeconfig, "get", "route", "-n", namespace, "-o", "json"))["items"]
    return [r["spec"]["host"] for r in found
            if (only is None or r["metadata"]["name"] in only)
            and not any(word in r["metadata"]["name"] for word in exclude)]


def collect_cluster(spec, cluster, base, args):
    name = cluster["name"]
    kubeconfig = (base / cluster["kubeconfig"]).resolve()
    if not kubeconfig.is_file():
        raise OcError(f"kubeconfig がありません: {kubeconfig}")
    local = cluster.get("local", False)
    target_cluster = LOCAL if local else name
    result = {"clusters": [], "targets": [], "hosts": []}
    wants_proxy = any(t.get("metricsPort") for t in cluster.get("targets", []))
    for namespace in namespaces(cluster, spec):
        result["targets"] += workloads(kubeconfig, target_cluster, namespace, cluster)
        result["hosts"] += [{"host": h, "note": f"{name} {namespace}"}
                            for h in route_hosts(kubeconfig, namespace, cluster.get("routes"),
                                                 cluster.get("excludeRoutes", spec.get("excludeRoutes", [])))]
    if local:
        return result
    entry = {"name": name, "url": oc(kubeconfig, "config", "view", "--minify", "-o",
                                     "jsonpath={.clusters[0].cluster.server}").strip(), "token": "", "ca": ""}
    ca = oc(kubeconfig, "config", "view", "--minify", "--raw", "-o",
            "jsonpath={.clusters[0].cluster.certificate-authority-data}").strip()
    if ca:
        entry["ca"] = base64.b64decode(ca).decode("ascii")
    first = namespaces(cluster, spec)[0]
    if args.setup_account:
        for namespace in namespaces(cluster, spec):
            oc(kubeconfig, "apply", "-f", "-", stdin=account_yaml(namespace, wants_proxy))
    if not args.no_token:
        if len(namespaces(cluster, spec)) > 1:
            print(f"  {name}: トークンは {first} のアカウントのものです。他のプロジェクトは権限を足してください",
                  file=sys.stderr)
        entry["token"] = oc(kubeconfig, "create", "token", ACCOUNT, "-n", first,
                            f"--duration={spec.get('tokenDuration', '720h')}").strip()
    result["clusters"].append(entry)
    return result


def collect_trino(spec, trino, base):
    """1サイト分の Trino の接続先。Route を読んで URL を作る。秘密の値は読まない (名前だけを書く)。"""
    site = trino.get("site", trino.get("cluster", ""))
    entry = {"site": site, "url": trino.get("url", ""), "user": trino.get("user", ""),
             "authorization": trino.get("authorization", ""), "tokenUrl": trino.get("tokenUrl", ""),
             "clientId": trino.get("clientId", ""), "clientSecret": trino.get("clientSecret", "")}
    try:
        if not entry["url"] or (not entry["tokenUrl"] and entry["clientId"]):
            cluster = next(c for c in spec["clusters"] if c["name"] == trino["cluster"])
            kubeconfig = (base / cluster["kubeconfig"]).resolve()
            if not entry["url"]:
                hosts = route_hosts(kubeconfig, trino.get("namespace") or namespaces(cluster, spec)[0],
                                    [trino.get("route", "dataproducts-trino")])
                entry["url"] = f"https://{hosts[0]}" if hosts else ""
            if not entry["tokenUrl"] and entry["clientId"]:
                hosts = route_hosts(kubeconfig, trino.get("keycloakNamespace", "keycloak"),
                                    [trino.get("keycloakRoute", "keycloak")])
                if hosts:
                    entry["tokenUrl"] = f"https://{hosts[0]}/realms/{trino.get('realm', 'sso')}/protocol/openid-connect/token"
    except OcError as e:
        print(f"  {site} の Trino の接続先を読めません: {e}", file=sys.stderr)
    if not entry["url"] or (entry["clientId"] and not entry["tokenUrl"]):
        print(f"  {site} の Trino の接続先が分からないので、含めません", file=sys.stderr)
        return None, []
    hosts = [{"host": url.split("//", 1)[1].split("/")[0], "note": f"Trino {site}".strip()}
             for url in (entry["url"], entry["tokenUrl"]) if url]
    return entry, hosts


def collect(spec, base, args):
    out = {"hosts": [{"host": h} for h in spec.get("hosts", [])], "clusters": [], "targets": []}
    failed = []
    for cluster in spec["clusters"]:
        print(f"{cluster['name']} を読んでいます…", file=sys.stderr)
        try:
            part = collect_cluster(spec, cluster, base, args)
        except OcError as e:
            failed.append(cluster["name"])
            print(f"  読めないので飛ばします: {e}", file=sys.stderr)
            continue
        for key, values in part.items():
            out[key] += values
    given = spec.get("trino") or []
    for trino in given if isinstance(given, list) else [given]:
        entry, hosts = collect_trino(spec, trino, base)
        if entry:
            out.setdefault("trino", []).append(entry)
            out["hosts"] += hosts
    if spec.get("disks"):
        out["disks"] = spec["disks"]
    if spec.get("products"):
        out["products"] = json.loads((base / spec["products"]).read_text(encoding="utf-8"))["products"]
    return out, failed


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("spec", type=Path, help="クラスタの一覧を書いた JSON")
    parser.add_argument("--setup-account", action="store_true", help="監視用アカウントを各クラスタに作る")
    parser.add_argument("--no-token", action="store_true", help="トークンを作らない")
    parser.add_argument("--copy", action="store_true", help="結果をクリップボードに入れる (macOS)")
    args = parser.parse_args(argv)
    if not args.no_token and not args.copy:
        parser.error("トークンを含む場合は --copy が必要です (含めないなら --no-token)")
    spec = json.loads(args.spec.read_text(encoding="utf-8"))
    if args.setup_account:
        names = [c["name"] for c in spec["clusters"] if not c.get("local")]
        print(f"次のクラスタに、読み取り用のアカウント {ACCOUNT} を作ります: {', '.join(names)}", file=sys.stderr)
        print("続けるには yes と入力してください: ", end="", file=sys.stderr, flush=True)
        if sys.stdin.readline().strip() != "yes":
            sys.exit("やめました。何も変えていません")
    out, failed = collect(spec, args.spec.resolve().parent, args)
    text = json.dumps(out, ensure_ascii=False)
    if args.copy:
        subprocess.run(["pbcopy"], input=text, text=True, check=True)
        print("クリップボードに入れました。「設定」→「一括設定」の貼り付け欄に貼り付けてください", file=sys.stderr)
    else:
        print(text)
    counts = "、".join(f"{k} {len(v)}件" for k, v in out.items() if isinstance(v, list))
    print(f"集めた内容: {counts}", file=sys.stderr)
    if failed:
        sys.exit(f"読めなかったクラスタ: {', '.join(failed)}")


if __name__ == "__main__":
    main()
