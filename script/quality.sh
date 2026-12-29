#!/usr/bin/env bash
# テスト、カバレッジ、静的検査、脆弱性とセキュリティの試験をまとめて実行し、target/test-report/index.html を作る。
# 使うもの: mvn (JDK 21)、python3、podman、semgrep、gitleaks、trivy、wapiti
# 動的試験 (Wapiti) は、データが空の一時環境を作って実行し、終わったら消す。手元の Gangi には触れない。
set -uo pipefail
cd "$(dirname "$0")/.."
POD=gangi-scan
PORT="${GANGI_SCAN_PORT:-18089}"
B="http://127.0.0.1:$PORT"
status=0

echo "== テスト、カバレッジ"
mvn -B -q clean verify </dev/null || status=1
echo "== Checkstyle、PMD、SpotBugs"
mvn -B -q checkstyle:checkstyle pmd:pmd spotbugs:spotbugs </dev/null || status=1

echo "== Semgrep"
mkdir -p target/semgrep-reports
semgrep scan --metrics=off --disable-version-check -q \
  --config p/java --config p/owasp-top-ten --config p/secrets --config p/javascript --config p/dockerfile \
  --exclude target --exclude src/test/scripts --exclude mvnw --json -o target/semgrep-reports/results.json . || status=1
echo "== gitleaks"
gitleaks detect --source . --redact --report-format json --report-path target/gitleaks-report.json || status=1
echo "== Trivy (配る jar)"
trivy rootfs --no-progress --scanners vuln,secret target/quarkus-app > target/trivy.txt || status=1

echo "== Wapiti"
if [ -f target/quarkus-app/quarkus-run.jar ]; then
  trap 'podman pod rm -f "$POD" >/dev/null 2>&1' EXIT
  podman pod rm -f "$POD" >/dev/null 2>&1
  podman pod create --name "$POD" -p "127.0.0.1:$PORT:8089" >/dev/null &&
    podman run -d --pod "$POD" --name "$POD-app" --memory 1g -v "$PWD/target/quarkus-app:/app:ro,z" \
      -e GANGI_DATA_DIR=/tmp/data registry.access.redhat.com/ubi9/openjdk-21:latest java -jar /app/quarkus-run.jar >/dev/null
  for _ in $(seq 60); do curl -fs "$B/q/health/ready" >/dev/null && break; sleep 1; done
  starts=()
  for p in hosts scenarios reports targets clusters clusters/registered disks products trino ai features settings me run record schedules; do
    starts+=(-s "$B/api/$p")
  done
  # SSRF や XXE の検査は外部のサーバーと通信するので入れない
  wapiti -u "$B/" "${starts[@]}" -H 'X-Gangi: 1' --scope folder --flush-session --max-scan-time 420 --max-attack-time 60 \
    -m backup,cookieflags,crlf,csp,exec,file,http_headers,htaccess,methods,permanentxss,redirect,sql,timesql,xss,shellshock \
    -f json -o target/wapiti.json >target/wapiti.log 2>&1 || status=1
else
  echo "jar が無いので実行しません"; status=1
fi

echo "== テストレポート"
python3 -I src/test/scripts/generate-report.py target gangi || status=1
exit $status
