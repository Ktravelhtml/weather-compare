#!/usr/bin/env bash
# ソラクラベ（Android）の新しい版を VPS に公開する。アプリはこれを見て「新しいバージョン」を出す。
#
#   scripts/release-android.sh "変更点のひとこと"
#
# 1. android/app/build.gradle.kts の versionCode を上げておく（上がっていないと公開しない）
# 2. リリースビルド → SoraKurabe.apk にコピー
# 3. VPS の /home/ubuntu/sorakurabe/ に APK と version.json を置く（Caddy が /sorakurabe/ で配信）
set -euo pipefail

NOTES="${1:-}"
HOST="ubuntu@133.242.172.99"
REMOTE_DIR="/home/ubuntu/sorakurabe"
BASE_URL="https://133-242-172-99.sslip.io/sorakurabe"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GRADLE="$ROOT/android/app/build.gradle.kts"
CODE=$(grep -oE 'versionCode = [0-9]+' "$GRADLE" | grep -oE '[0-9]+')
NAME=$(grep -oE 'versionName = "[^"]+"' "$GRADLE" | sed -E 's/.*"(.*)"/\1/')

LIVE=$(curl -fsS "$BASE_URL/version.json?t=$(date +%s)" | grep -oE '"versionCode": *[0-9]+' | grep -oE '[0-9]+' || echo 0)
if [ "$CODE" -le "$LIVE" ]; then
  echo "versionCode $CODE は公開中の $LIVE 以下です。build.gradle.kts の versionCode を上げてください。" >&2
  exit 1
fi

export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Android/Android Studio/jbr}"
(cd "$ROOT/android" && ./gradlew --no-daemon -q assembleRelease)
APK="$ROOT/android/app/build/outputs/apk/release/app-release.apk"
cp "$APK" "$ROOT/SoraKurabe.apk"

FILE="SoraKurabe-$NAME.apk"
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
SIZE=$(wc -c < "$APK" | tr -d ' ')
TMP=$(mktemp -d)
python - "$CODE" "$NAME" "$FILE" "$SHA" "$SIZE" "$NOTES" > "$TMP/version.json" <<'EOF'
import json, sys
code, name, apk, sha, size, notes = sys.argv[1:]
print(json.dumps({"versionCode": int(code), "versionName": name, "apk": apk, "sha256": sha, "size": int(size), "notes": notes}, ensure_ascii=False))
EOF

# APK を先に置き、最後に version.json を差し替える（途中の版をアプリが見ないように）
scp -q "$APK" "$HOST:$REMOTE_DIR/$FILE.tmp"
scp -q "$TMP/version.json" "$HOST:$REMOTE_DIR/version.json.tmp"
ssh "$HOST" "cd $REMOTE_DIR && chmod 644 $FILE.tmp version.json.tmp && mv $FILE.tmp $FILE && mv version.json.tmp version.json && ls -t SoraKurabe-*.apk | tail -n +4 | xargs -r rm --"
rm -rf "$TMP"

echo "公開しました: $NAME (versionCode $CODE)"
curl -fsS "$BASE_URL/version.json?t=$(date +%s)"; echo
