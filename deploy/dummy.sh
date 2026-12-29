#!/usr/bin/env bash
# 手元で試すダミーアプリを、Gangi と同じ Pod で起動・停止する。先に deploy/podman.sh up をしておく。
#   deploy/dummy.sh up   [shop] [quarkus] [keycloak] [kafka]   起動（名前を省くと GANGI_DUMMIES の分）
#   deploy/dummy.sh down [shop] [quarkus] [keycloak] [kafka]   停止（名前を省くと全部）
# shop      練習用のダミー店。http://localhost:8088
# quarkus   Quarkus の指標（/q/metrics）を出すアプリ。Pod の中の http://localhost:8091
# keycloak  ログインを試す Keycloak。http://localhost:8180（shop も起動する）
# kafka     Kafka と、注文を Kafka に流すアプリ。http://localhost:8092
# 手元のブラウザから shop、keycloak、kafka を開くには、podman.sh up のときに選んでおく（ポートは Pod を作るときに決まる）。
set -euo pipefail
cd "$(dirname "$0")/.."
# podman.sh と同じく、指定が無ければ deploy/local.env を読む
if [ -z "${GANGI_DUMMIES+x}" ] && [ -f deploy/local.env ]; then
  . deploy/local.env
fi
action="${1:-up}"
[ $# -gt 0 ] && shift
names="${*:-}"
if [ -z "$names" ]; then
  if [ "$action" = down ]; then names="shop quarkus keycloak kafka"; else names="${GANGI_DUMMIES:-}"; fi
fi
names="${names//,/ }"
[[ " $names " == *" all "* ]] && names="shop quarkus keycloak kafka"
[[ " $names " == *" keycloak "* && $action == up && " $names " != *" shop "* ]] && names="shop $names"

case "$action" in
  up | down) ;;
  *) echo "使い方: $0 up|down [shop] [quarkus] [keycloak] [kafka]" >&2; exit 1 ;;
esac
if [ -z "${names// /}" ]; then
  echo "起動するダミーアプリが指定されていません。例: $0 up shop keycloak（または deploy/local.env に GANGI_DUMMIES を書く）" >&2
  exit 1
fi
if [ "$action" = up ] && ! podman pod exists gangi; then
  echo "Gangi が起動していません。先に deploy/podman.sh up を実行してください。" >&2
  exit 1
fi

for name in $names; do
  case "$name" in
    shop | quarkus | keycloak | kafka) ;;
    *) echo "ダミーアプリの名前は shop、quarkus、keycloak、kafka、all です: $name" >&2; exit 1 ;;
  esac
done

for name in $names; do
  podman rm -f "gangi-$([ "$name" = shop ] && echo dummy || echo "$name")" >/dev/null 2>&1 || true
  [ "$name" = kafka ] && { podman rm -f gangi-orders >/dev/null 2>&1 || true; }
  [ "$action" = down ] && { echo "停止しました: $name"; continue; }
  case "$name" in
    shop)
      podman run -d --pod gangi --name gangi-dummy -v "$PWD/dummy/shop:/dummy:ro,z" \
        $([[ " $names " == *" keycloak "* ]] && echo "-e KEYCLOAK_URL=http://localhost:8180") \
        localhost/gangi-recorder:latest node /dummy/site.js >/dev/null
      echo "ダミー店:       http://localhost:${GANGI_DUMMY_PORT:-8088}"
      ;;
    quarkus)
      podman build -t localhost/quarkus-demo:latest dummy/quarkus
      # 監視の偽の上限（CPU 2、メモリ 512Mi）に合わせる
      podman run -d --pod gangi --name gangi-quarkus --cpus 2 --memory 512m localhost/quarkus-demo:latest >/dev/null
      echo "ダミーの Quarkus: http://localhost:8091（Pod の中だけ）"
      ;;
    kafka)
      podman build -t localhost/kafka-demo:latest dummy/kafka
      # ブローカーは 1 台。データは残さない
      podman run -d --pod gangi --name gangi-kafka --memory 1g docker.io/apache/kafka-native:4.1.0 >/dev/null
      podman run -d --pod gangi --name gangi-orders --memory 512m localhost/kafka-demo:latest >/dev/null
      echo "Kafka の注文アプリ: http://localhost:8092"
      ;;
    keycloak)
      # 利用者とクライアントは dummy/keycloak/realm.json。手元で試すためだけの値
      podman run -d --pod gangi --name gangi-keycloak --memory 1g \
        -v "$PWD/dummy/keycloak:/opt/keycloak/data/import:ro,z" \
        quay.io/keycloak/keycloak:26.8.2 start-dev --import-realm --http-port=8180 >/dev/null
      echo "Keycloak:       http://localhost:8180（起動に数十秒かかります）"
      ;;
  esac
done
