#!/usr/bin/env bash
# Build the audited offline fixture only. Never run Gradle code from a model.
set -euo pipefail
umask 077
out=$(realpath "${1:?test directory}")
T=${LUMEN_TOOLCHAIN:?}
BT=$T/sdk/android-15
AJ=$T/sdk/android-35/android.jar
b=$(mktemp -d)
trap 'rm -rf "$b"' EXIT
python3 - "$out" "$b" <<'PY'
from pathlib import Path
import sys, zipfile
out,b=map(Path,sys.argv[1:])
root=Path("qa/complex401/game")
expected={f.relative_to(root).as_posix():f.read_bytes() for f in root.rglob("*") if f.is_file()}
def valid(z):
    return sorted(z.namelist())==sorted(expected) and all(z.getinfo(k).file_size==len(v) and z.read(k)==v for k,v in expected.items())
with zipfile.ZipFile(out/'partial.zip') as z:
    if valid(z): raise ValueError('settings alone accepted')
with zipfile.ZipFile(out/'Orbit.zip') as z:
    if not valid(z): raise ValueError('unexpected or incomplete project')
    for path in expected:
        local=b/'project'/path
        local.parent.mkdir(exist_ok=True,parents=True)
        local.write_bytes(z.read(path))
    (b/'MainActivity.kt').write_bytes(z.read('app/src/main/java/MainActivity.kt'))
    (b/'AndroidManifest.xml').write_bytes(z.read('app/src/main/AndroidManifest.xml').replace(b'<manifest ',b'<manifest package="dev.spark.orbitdemo" '))
PY
if [[ ${2:-} == --gradle ]]; then
    # Requires an isolated runner with a prewarmed cache. No downloaded wrapper.
    : "${ANDROID_HOME:?Set ANDROID_HOME for Gradle with SDK 35}"
    gradle --offline --no-daemon -p "$b/project" :app:assembleDebug
    apk="$b/project/app/build/outputs/apk/debug/app-debug.apk"
    "$BT/apksigner" verify --verbose "$apk"
    "$BT/aapt" dump badging "$apk" | grep "launchable-activity: name='dev.spark.orbitdemo.MainActivity'"
    cp "$apk" "$out/Orbit-gradle-debug.apk"
    exit 0
fi
"$BT/aapt2" link -I "$AJ" --manifest "$b/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 --version-code 1 --version-name 1.0 -o "$b/base.apk"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$AJ:$T/compiler/stdlib.jar" "$b/MainActivity.kt" -d "$b/game.jar"
mkdir "$b/dex"
java -Xmx1g -cp "$T/r8.jar" com.android.tools.r8.D8 --min-api 26 --lib "$AJ" --output "$b/dex" "$b/game.jar" "$T/compiler/stdlib.jar"
(cd "$b/dex" && zip -q ../base.apk classes.dex)
"$BT/zipalign" -P 16 4 "$b/base.apk" "$b/aligned.apk"
export DEMO_PASS=$(openssl rand -hex 16)
keytool -genkeypair -alias orbit -keyalg RSA -keystore "$b/demo.p12" -storepass:env DEMO_PASS -validity 365 -dname 'CN=Orbit Test'
"$BT/apksigner" sign --ks "$b/demo.p12" --ks-pass env:DEMO_PASS --out "$out/Orbit-test.apk" "$b/aligned.apk"
"$BT/apksigner" verify --verbose "$out/Orbit-test.apk"
"$BT/zipalign" -c -P 16 4 "$out/Orbit-test.apk"
"$BT/aapt" dump badging "$out/Orbit-test.apk" | grep "launchable-activity: name='dev.spark.orbitdemo.MainActivity'"
