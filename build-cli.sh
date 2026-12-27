#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export LC_ALL=C.UTF-8 TZ=UTC
mode=${1:---unsigned}
case "$mode" in --jar|--unsigned|--sign) ;; *) echo 'Usage: build-cli.sh [--jar|--unsigned|--sign]' >&2; exit 2;; esac
TC="${LUMEN_TOOLCHAIN:-$PWD/../spark-toolchain}"
TC=$(realpath "$TC")
(cd "$TC" && sha256sum --quiet -c "$OLDPWD/toolchain-sha256.txt")
SDK="$TC/sdk"; BT="$SDK/android-15"; AJ="$SDK/android-35/android.jar"; C="$TC/compiler"; P="$TC/pdf"
OUT=$(realpath -m "${SPARK_BUILD_OUT:-$PWD/out}"); B="$OUT/work"
sha256sum -c native-calculator-sha256.txt
sha256sum -c native-quickjs-sha256.txt
sha256sum -c native-size-sha256.txt
sha256sum -c web-libraries-sha256.txt
mapfile -t WEB_JARS < <(awk '{print $2}' web-libraries-sha256.txt)
WEB_CP=$(IFS=:; echo "${WEB_JARS[*]}")
mkdir -p "$OUT"
B=$(mktemp -d "$OUT/build.XXXXXXXX")
mkdir -p "$B/assets" "$B/dex"
publish(){
    if [[ -d "$OUT/work" && ! -L "$OUT/work" ]]; then
        mv "$OUT/work" "$(mktemp -d "$OUT/previous.XXXXXXXX")/work"
    fi
    ln -sfn "$(basename "$B")" "$OUT/work"
    sha256sum "$OUT/work/app.jar" | tee "$OUT/app.sha256"
}
cp -R app/src/main/assets/. "$B/assets/"
cp -R "$P/extracted/assets/." "$B/assets/"
"$BT/aapt2" compile --dir app/src/main/res -o "$B/resources.zip"
"$BT/aapt2" link -I "$AJ" --manifest app/src/main/AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 34 --version-code 103 --version-name 6.0.4 -A "$B/assets" -o "$B/base.apk" "$B/resources.zip"
mapfile -t FILES < <(find app/src/main/java -name '*.kt' | sort)
CP="$AJ:$C/stdlib.jar:$P/extracted/classes.jar:$P/bcprov.jar:$P/bcpkix.jar:$P/bcutil.jar:$WEB_CP"
java -Xmx2g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -cp "$CP" -d "$B/app.jar" "${FILES[@]}"
if [[ $mode == --jar ]]; then publish; exit 0; fi
# Java multi-release variants are not Android bytecode inputs.
python3 - "$P" "$B" "${WEB_JARS[@]}" <<'PY'
import sys, zipfile, pathlib
p,b=map(pathlib.Path,sys.argv[1:3])
for src in [p/(n+'.jar') for n in ('bcprov','bcpkix','bcutil')]+list(map(pathlib.Path,sys.argv[3:])):
 with zipfile.ZipFile(src) as z, zipfile.ZipFile(b/src.name,'w',zipfile.ZIP_DEFLATED) as out:
  for i in z.infolist():
   if i.filename.endswith('.class') and not i.filename.startswith('META-INF/') and not i.filename.endswith('module-info.class'):
    out.writestr(zipfile.ZipInfo(i.filename),z.read(i),compress_type=zipfile.ZIP_DEFLATED)
PY
WEB_DEX=()
for f in "${WEB_JARS[@]}"; do WEB_DEX+=("$B/${f##*/}"); done
java -Xmx2g -cp "$TC/r8.jar" com.android.tools.r8.D8 --min-api 26 --lib "$AJ" --output "$B/dex" "$B/app.jar" "$C/stdlib.jar" "$P/extracted/classes.jar" "$B/bcprov.jar" "$B/bcpkix.jar" "$B/bcutil.jar" "${WEB_DEX[@]}"
python3 - "$B" <<'PY'
import sys,pathlib,zipfile
p=pathlib.Path(sys.argv[1])
with zipfile.ZipFile(p/'base.apk','a',zipfile.ZIP_DEFLATED) as z:
 def add(f,name,method=zipfile.ZIP_STORED):
  z.writestr(zipfile.ZipInfo(name),f.read_bytes(),compress_type=method)
 dex=sorted((p/'dex').glob('classes*.dex'))
 if not dex: raise SystemExit('D8 produced no classes')
 for f in dex: add(f,f.name,zipfile.ZIP_DEFLATED)
 for abi in ('arm64-v8a','x86_64'):
  f=pathlib.Path('app/src/main/jniLibs')/abi/'libspark_calculator_jni.so'
  if not f.is_file(): raise SystemExit(f'Missing verified Rust calculator for {abi}')
  add(f,f'lib/{abi}/libspark_calculator_jni.so')
  qjs=pathlib.Path('app/src/main/jniLibs')/abi/'libspark_quickjs_jni.so'
  if not qjs.is_file(): raise SystemExit(f'Missing verified QuickJS worker for {abi}')
  add(qjs,f'lib/{abi}/libspark_quickjs_jni.so')
  add(f.parent/'libmonolith_size.so',f'lib/{abi}/libmonolith_size.so')
PY
"$BT/zipalign" -f -P 16 4 "$B/base.apk" "$B/aligned.apk"
"$BT/zipalign" -c -P 16 4 "$B/aligned.apk"
publish
sha256sum "$OUT/work/aligned.apk"
if [[ $mode == --unsigned ]]; then echo "Unsigned test package only"; exit 0; fi
KEY="${LUMEN_KEYSTORE:?Signing requires an explicitly supplied private keystore}"
: "${LUMEN_KEYSTORE_PASSWORD:?Supply signing store password securely via environment}"
: "${LUMEN_KEY_PASSWORD:?Supply signing key password securely via environment}"
: "${LUMEN_KEY_ALIAS:?Supply signing key alias}"
if [ ! -f "$KEY" ]; then echo "Signing keystore unavailable" >&2; exit 1; fi
"$BT/apksigner" sign --ks "$KEY" --ks-pass env:LUMEN_KEYSTORE_PASSWORD --key-pass env:LUMEN_KEY_PASSWORD --ks-key-alias "$LUMEN_KEY_ALIAS" --out "$OUT/Monolith-6.0.4.apk" "$B/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT/Monolith-6.0.4.apk"
"$BT/aapt" dump badging "$OUT/Monolith-6.0.4.apk" | sed -n '1,15p'
sha256sum "$OUT/Monolith-6.0.4.apk"
