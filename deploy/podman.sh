#!/usr/bin/env bash
# Gangi Performance Suite と記録用ブラウザを、手元の Podman の 1 つの Pod で動かす。
#   deploy/podman.sh up     ビルドして起動  (画面: http://localhost:8089)
#   deploy/podman.sh down   停止 (データは残る)
# 使える環境変数:
#   KAIDAN_ALLOWED_HOSTS  負荷をかけてよいホスト (カンマ区切り)
#   KAIDAN_PASSWORD       設定すると Basic 認証 (ユーザー名 kaidan)
#   KAIDAN_PORT           手元のポート (既定 8089)
#   KAIDAN_DUMMY_PORT     練習用ダミー店のポート (既定 8088)
set -euo pipefail
cd "$(dirname "$0")/.."
POD=kaidan-load
PORT="${KAIDAN_PORT:-8089}"
DUMMY="${KAIDAN_DUMMY_PORT:-8088}"
HOSTS="${KAIDAN_ALLOWED_HOSTS:--}"

case "${1:-up}" in
  up)
    podman build -t localhost/kaidan-load:latest -f deploy/Dockerfile .
    podman build -t localhost/kaidan-recorder:latest recorder
    podman pod rm -f "$POD" >/dev/null 2>&1 || true
    # 手元からだけ使えるように 127.0.0.1 で公開する。記録用ブラウザは Pod の中だけ
    podman pod create --name "$POD" -p "127.0.0.1:${PORT}:8089" -p "127.0.0.1:${DUMMY}:8088" >/dev/null
    # 練習用のダミー店。記録用ブラウザと負荷をかける側からは http://localhost:8088
    podman run -d --pod "$POD" --name kaidan-dummy -v "$PWD/dummy:/dummy:ro,z" localhost/kaidan-recorder:latest node /dummy/site.js >/dev/null
    podman run -d --pod "$POD" --name kaidan-recorder --shm-size=512m localhost/kaidan-recorder:latest >/dev/null
    # パスワードは値をコマンドラインに出さず、環境変数の名前だけを渡す
    podman run -d --pod "$POD" --name kaidan-app -v kaidan-load-data:/deployments/data \
      -e "KAIDAN_ALLOWED_HOSTS=${HOSTS}" ${KAIDAN_PASSWORD:+-e KAIDAN_PASSWORD} \
      $(compgen -e | grep '^KAIDAN_SECRET_' | sed 's/^/-e /') localhost/kaidan-load:latest >/dev/null
    echo "Gangi Performance Suite: http://localhost:${PORT}"
    echo "ダミー店:    http://localhost:${DUMMY}"
    ;;
  down)
    podman pod rm -f "$POD"
    ;;
  *)
    echo "使い方: $0 up|down" >&2
    exit 1
    ;;
esac
