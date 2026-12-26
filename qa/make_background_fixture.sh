#!/usr/bin/env bash
# Disposable Android-only fixture variant. Never installs the production package,
# never uses a real API key, and never opens a provider connection.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.."; pwd)"
OUT="$(realpath -m "${1:?Usage: make_background_fixture.sh /tmp/output.apk [--prepare-only]}")"
[[ "$OUT" == /tmp/* ]] || { echo 'Choose a temporary fixture output'; exit 1; }
TMP="$(mktemp -d /tmp/lumen-background-fixture.XXXXXX)"
if [[ "${2:-}" != --prepare-only ]]; then trap 'rm -rf "$TMP"' EXIT; fi
cp -a "$ROOT/app" "$TMP/"
cp "$ROOT/build-cli.sh" "$TMP/"
python3 - "$TMP" <<'PY'
import sys,re,pathlib
root=pathlib.Path(sys.argv[1]); src=root/'app/src/main/java/dev/lumen/chat'; manifest=root/'app/src/main/AndroidManifest.xml'
s=manifest.read_text(); assert s.count('package="dev.lumen.chat.preview"')==1
s=s.replace('package="dev.lumen.chat.preview"','package="dev.lumen.chat.backgroundqa"')
s=s.replace('android:label="Lumen Preview"','android:label="Lumen Background QA"')
manifest.write_text(s)
api=src/'Api.kt'; s=api.read_text(); a=s.index('object ApiClient {'); b=s.index('\ninternal class OpenAiTransport',a)
# Existing production transport remains compiled for API tests but fixture ApiClient cannot call it.
fixture='''object ApiClient {
    fun listModels(config: ApiConfig, call: ApiCall = ApiCall()): List<ModelInfo> {
        call.check()
        return listOf(ModelInfo("lumen-background-fixture", "Background QA", contextWindow=32768, supportsImages=false))
    }
    fun stream(
        config: ApiConfig, model: String, messages: List<RequestMessage>, reasoningEffort: String?=null,
        temperature: Double?=null, call: ApiCall=ApiCall(), onDelta: (String)->Unit
    ): ApiUsage? {
        require(model=="lumen-background-fixture") { "QA fixture only" }
        require(config.baseUrl.trimEnd('/')=="https://fixture.invalid/v1") { "QA fixture only" }
        val user=messages.lastOrNull{it.role=="user"}?.text.orEmpty()
        call.check()
        onDelta("qa_begin|")
        for (i in 1..28) {
            // Long enough to go HOME/close Activity/revoke notification permission.
            repeat(10) { Thread.sleep(100); call.check() }
            onDelta("chunk-$i|")
            if (user.contains("QA_ERROR")&&i==4) throw ApiException("QA fixture failure")
        }
        call.check()
        onDelta("qa_done|")
        return ApiUsage(23,31,11)
    }
}
'''
api.write_text(s[:a]+fixture+s[b:])
# Test key accessor skips Keystore only for an impossible/reserved host. No real secret stored.
data=src/'Data.kt'; s=data.read_text(); anchor='fun apiKeyFor(baseUrl: String): String = synchronized(lock) {'
assert s.count(anchor)==1
s=s.replace(anchor,anchor+'\n        if(baseUrl.trimEnd(\'/\')=="https://fixture.invalid/v1") return@synchronized "dummy-fixture-key"')
data.write_text(s)
assert 'dev.lumen.chat.backgroundqa' in manifest.read_text()
assert 'qa_begin|' in api.read_text()
PY
if [[ "${2:-}" == --prepare-only ]]; then
  echo "Prepared fixture source only: $TMP"; exit 0
fi
keytool -genkeypair -storetype PKCS12 -keystore "$TMP/qa-key.p12" -storepass android -keypass android \
  -alias lumen-dev -keyalg RSA -keysize 2048 -validity 10 -dname 'CN=Lumen Offline Background QA' >/dev/null 2>&1
(cd "$TMP"; LUMEN_KEYSTORE="$TMP/qa-key.p12" bash build-cli.sh)
APK="$(find "$TMP/out" -maxdepth 1 -name '*.apk' -print -quit)"
[[ -f "$APK" ]]
BT="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}/sdk/android-15"
"$BT/aapt" dump badging "$APK" | grep -q "package: name='dev.lumen.chat.backgroundqa'"
cp "$APK" "$OUT"
printf 'Fixture APK only, separate package + key, synthetic stream: %s\n' "$OUT"
