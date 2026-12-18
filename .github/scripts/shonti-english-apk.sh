#!/usr/bin/env bash
# English install (owner 2026-12-18): makes ShontiNuvio-English.apk from a built APK. Same app, same version, one extra
# file assets/shonti_edition.txt = "en" (read by ShontiEdition on the first start of a fresh install: English app,
# English titles and catalogs, English subtitles first). Re-signed with the same key, so it updates like the regular
# APK and the regular APK updates it. Used by shonti-build.yml (TV) and shonti-mobile-build.yml (phone).
# Usage: shonti-english-apk.sh <in.apk> <out.apk>; signing from NUVIO_RELEASE_* env (the CI signing config).
set -euo pipefail
IN="$1"; OUT="$2"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
echo "build-tools: $BT"
work=$(mktemp -d)
mkdir -p "$work/assets"
printf 'en\n' > "$work/assets/shonti_edition.txt"
cp "$IN" "$work/in.apk"
# Stored (not compressed) like the other small assets; the old signature is replaced by apksigner below.
(cd "$work" && zip -q -X -0 in.apk assets/shonti_edition.txt)
"$BT/zipalign" -f -p 4 "$work/in.apk" "$work/aligned.apk"
"$BT/apksigner" sign \
  --ks "$NUVIO_RELEASE_STORE_FILE" --ks-key-alias "$NUVIO_RELEASE_KEY_ALIAS" \
  --ks-pass "pass:$NUVIO_RELEASE_STORE_PASSWORD" --key-pass "pass:$NUVIO_RELEASE_KEY_PASSWORD" \
  --out "$OUT" "$work/aligned.apk"
"$BT/apksigner" verify "$OUT"
# Same signing certificate as the regular APK, or in-app updates between the two would fail.
# Same signing certificate as the regular APK, or in-app updates between the two would fail. Read straight from the
# v2/v3 signature blocks (apksigner's --print-certs wording differs between build-tools versions).
here=$(dirname "$0")
a=$(python3 "$here/apk-signer-digest.py" "$IN"); b=$(python3 "$here/apk-signer-digest.py" "$OUT")
echo "regular APK signer SHA-256: $a"; echo "English APK signer SHA-256: $b"
[ -n "$a" ] && [ "$a" = "$b" ] || { echo "::error::English APK signed with a different certificate"; exit 1; }
[ "$(unzip -p "$OUT" assets/shonti_edition.txt | tr -d '\r\n')" = "en" ] || { echo "::error::edition file missing"; exit 1; }
ls -l "$OUT"
rm -rf "$work"
