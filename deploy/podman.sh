#!/usr/bin/env bash
# Gangi Performance Suite と記録用ブラウザを、手元の Podman の 1 つの Pod で動かす。
#   deploy/podman.sh up     ビルドして起動  (画面: http://localhost:8089)
#   deploy/podman.sh down   停止 (データは残る)
# 使える環境変数:
#   GANGI_ALLOWED_HOSTS  負荷をかけてよいホスト (カンマ区切り)
#   GANGI_PASSWORD       設定すると Basic 認証 (ユーザー名 gangi)
#   GANGI_PORT           手元のポート (既定 8089)
#   GANGI_DUMMY_PORT     練習用ダミー店のポート (既定 8088)
#   GANGI_DUMMIES        起動するダミーアプリ (shop,quarkus,keycloak,kafka か all。既定は起動しない)
# 毎回指定しない場合は、deploy/local.env に書く (例: deploy/local.env.example)
set -euo pipefail
cd "$(dirname "$0")/.."
POD=gangi
if [ -z "${GANGI_DUMMIES+x}" ] && [ -f deploy/local.env ]; then
  . deploy/local.env
fi
export GANGI_DUMMIES="${GANGI_DUMMIES:-}"
PORT="${GANGI_PORT:-8089}"
DUMMY="${GANGI_DUMMY_PORT:-8088}"
HOSTS="${GANGI_ALLOWED_HOSTS:--}"

case "${1:-up}" in
  up)
    podman build -t localhost/gangi:latest -f deploy/Dockerfile .
    podman build -t localhost/gangi-recorder:latest recorder
    podman pod rm -f "$POD" >/dev/null 2>&1 || true
    # 手元からだけ使えるように 127.0.0.1 で公開する。記録用ブラウザは Pod の中だけ
    ports=(-p "127.0.0.1:${PORT}:8089")
    [[ "$GANGI_DUMMIES" =~ shop|keycloak|all ]] && ports+=(-p "127.0.0.1:${DUMMY}:8088")
    [[ "$GANGI_DUMMIES" =~ keycloak|all ]] && ports+=(-p "127.0.0.1:8180:8180")
    [[ "$GANGI_DUMMIES" =~ kafka|all ]] && ports+=(-p "127.0.0.1:8092:8092")
    podman pod create --name "$POD" "${ports[@]}" >/dev/null
    podman run -d --pod "$POD" --name gangi-recorder --shm-size=512m localhost/gangi-recorder:latest >/dev/null
    # パスワードは値をコマンドラインに出さず、環境変数の名前だけを渡す
    podman run -d --pod "$POD" --name gangi-app -v gangi-data:/deployments/data \
      -e "GANGI_ALLOWED_HOSTS=${HOSTS}" -e GANGI_UI_SECRETS=true ${GANGI_PASSWORD:+-e GANGI_PASSWORD} \
      $(compgen -e | grep '^GANGI_SECRET_' | sed 's/^/-e /') localhost/gangi:latest >/dev/null
    echo "Gangi Performance Suite: http://localhost:${PORT}"
    [ -z "$GANGI_DUMMIES" ] || deploy/dummy.sh up
    ;;
  down)
    podman pod rm -f "$POD"
    ;;
  *)
    echo "使い方: $0 up|down" >&2
    exit 1
    ;;
esac
