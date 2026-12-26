#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
apk="$(realpath "$1")"; tools="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")/sdk/android-15"
sha256sum "$apk"; unzip -tq "$apk"
badging=$("$tools/aapt2" dump badging "$apk")
[[ "$badging" == *"name='dev.lumen.chat.preview' versionCode='46' versionName='2.7.0-runtime-beta'"* ]]
[[ "$badging" == *"minSdkVersion:'26'"* && "$badging" == *"targetSdkVersion:'34'"* ]]
printf '%s\n' "$badging" | grep -E '^package:|^minSdkVersion:|^targetSdkVersion:|^native-code:'
cert=$("$tools/apksigner" verify --verbose --print-certs "$apk")
[[ "$cert" == *"Signer #1 certificate SHA-256 digest: e9c844427a3cb54db7c39eee4cf35f1dcef93e99eacf5022b0d364520d27d5c4"* ]]
[[ "$cert" == *"Verified using v2 scheme (APK Signature Scheme v2): true"* && "$cert" == *"Number of signers: 1"* ]]
printf '%s\n' "$cert" | grep -E 'Verified using v[23] scheme|certificate SHA-256 digest|Number of signers'
"$tools/zipalign" -c -P 16 4 "$apk"
python3 - "$apk" <<'PY'
import sys,zipfile,struct,re,pathlib,hashlib
apk=sys.argv[1]
with zipfile.ZipFile(apk) as z:
  names=z.namelist(); assert len(names)==len(set(names)), 'duplicate archive names'
  assert all(not re.search(r'\.(?:keystore|jks|pem|p12|pfx)$|(^|[/_.-])(?:api.?key|secret|passwd|password)([/_.-]|$)',n,re.I) for n in names)
  for abi, machine in [('arm64-v8a',183),('x86_64',62)]:
    for lib in ['libspark_calculator_jni.so','libspark_quickjs_jni.so']:
      name=f'lib/{abi}/{lib}'; data=z.read(name)
      assert data[:6]==b'\x7fELF\x02\x01' and struct.unpack_from('<H',data,18)[0]==machine,name
      phoff=struct.unpack_from('<Q',data,32)[0]; phentsize,phnum=struct.unpack_from('<HH',data,54)
      loads=[struct.unpack_from('<IIQQQQQQ',data,phoff+i*phentsize) for i in range(phnum)]
      assert all(p[-1]>=16384 and (p[2]%16384)==(p[3]%16384) for p in loads if p[0]==1),name
      src=pathlib.Path('app/src/main/jniLibs')/abi/lib
      assert hashlib.sha256(data).digest()==hashlib.sha256(src.read_bytes()).digest(),name
      print('PASS native 16KiB PT_LOAD and bytes:',abi,lib,len(data))
  dex=b''.join(z.read(n) for n in names if re.fullmatch(r'classes\d*\.dex',n))
  for c in ('Ldev/lumen/chat/PublicPageReader;','Ldev/lumen/chat/NativeQuickJs;','Ldev/lumen/chat/QuickJsSandboxService;','Lokhttp3/OkHttpClient;','Lorg/jsoup/Jsoup;'):
    assert c.encode() in dex,c
    print('PASS APK descriptor',c)
  assert any('QuickJS' in n and 'LICENSE' in n for n in names), 'missing QuickJS notice'
  assert any('jsoup' in n.lower() and 'license' in n.lower() for n in names), 'missing jsoup notice'
  assert any('OkHttp-Okio' in n for n in names), 'missing web library notice'
PY
worker=$("$tools/aapt" dump xmltree "$apk" AndroidManifest.xml | grep -A3 'QuickJsSandboxService')
printf '%s\n' "$worker"
[[ "$worker" == *'android:exported(0x01010010)=(type 0x12)0x0'* ]]
[[ "$worker" == *'android:isolatedProcess(0x010103a9)=(type 0x12)0xffffffff'* ]]
[[ "$worker" == *':quickjs_sandbox'* ]]
echo 'PASS actual signed APK integrity, matching package/update signature, native ABI, relevant DEX and license.'
