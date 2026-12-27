#!/usr/bin/env bash
# Quarkus の指標（/q/metrics）を手元で試すダミーアプリ。先に deploy/podman.sh up をしておく。
#   deploy/quarkus-demo.sh up     ビルドして、同じ Pod で起動 (Pod の中の http://localhost:8091)
#   deploy/quarkus-demo.sh down   停止
# podman.sh up をやり直すと Pod ごと消えるので、もう一度 up する。
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-up}" in
  up)
    podman build -t localhost/quarkus-demo:latest dummy-quarkus
    podman rm -f kaidan-quarkus >/dev/null 2>&1 || true
    # 監視の偽の上限（CPU 2、メモリ 512Mi）に合わせる
    podman run -d --pod kaidan-load --name kaidan-quarkus --cpus 2 --memory 512m localhost/quarkus-demo:latest >/dev/null
    echo "ダミーの Quarkus: http://localhost:8091（Pod の中だけ）"
    ;;
  down)
    podman rm -f kaidan-quarkus
    ;;
  *)
    echo "使い方: $0 up|down" >&2
    exit 1
    ;;
esac
