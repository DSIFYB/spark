#!/usr/bin/env bash
# Read-only APK identity, native/runtime and artifact-equivalence gate.
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")" && pwd)"
project="$(cd -- "$qa/../.." && pwd)"
candidate="$(realpath "${1:?candidate APK}")"
jar="$(realpath "${2:?exact candidate app.jar}")"
baseline="$(realpath "${3:?stable 2.7.1 APK}")"
expected_code="${4:?expected candidate versionCode}"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
bt="$toolchain/sdk/android-15"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

for label in candidate baseline; do
    apk="${!label}"
    "$bt/apksigner" verify --verbose --print-certs "$apk" > "$tmp/$label.sig"
    "$bt/aapt" dump badging "$apk" > "$tmp/$label.badging"
    "$bt/aapt" dump xmltree "$apk" AndroidManifest.xml > "$tmp/$label.manifest"
done
"$bt/zipalign" -c -P 16 4 "$candidate"

python3 - "$tmp" "$project" "$candidate" "$jar" "$baseline" "$expected_code" <<'PY'
from pathlib import Path
import re
import struct
import sys
import zipfile

tmp, root, apk, jar, baseline = map(Path, sys.argv[1:6])
expected_code = int(sys.argv[6])

def badging(label):
    value = (tmp / (label + ".badging")).read_text()
    package, code, name = re.search(
        r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", value
    ).groups()
    return package, int(code), name, value

def cert(label):
    value = (tmp / (label + ".sig")).read_text()
    assert "Number of signers: 1" in value and "APK Signature Scheme v2): true" in value
    return re.search(r"certificate SHA-256 digest: ([a-f0-9]{64})", value).group(1)

package, code, version, candidate_badging = badging("candidate")
old_package, old_code, _, old_badging = badging("baseline")
assert package == old_package == "dev.lumen.chat.preview"
assert code == expected_code
assert code > old_code or apk.read_bytes() == baseline.read_bytes(), "Candidate will not update stable monotonically"
assert "launchable-activity: name='dev.lumen.chat.MainActivity'" in candidate_badging
assert set(re.findall(r"^uses-permission: .*", candidate_badging, re.M)) == set(
    re.findall(r"^uses-permission: .*", old_badging, re.M)
), "Unexpected permission drift"
assert cert("candidate") == cert("baseline"), "Update signing certificate changed"
manifest = (tmp / "candidate.manifest").read_text()
assert "android:allowBackup(0x01010280)=(type 0x12)0x0" in manifest
assert "android:usesCleartextTraffic(0x010104ec)=(type 0x12)0x0" in manifest
assert not re.search(r"android:debuggable[^\n]*0xffffffff", manifest)
worker = manifest.split('"dev.lumen.chat.QuickJsSandboxService"', 1)[1].split("E: service", 1)[0]
assert '"\x3aquickjs_sandbox"' in worker
assert "android:isolatedProcess(0x010103a9)=(type 0x12)0xffffffff" in worker
assert "android:exported(0x01010010)=(type 0x12)0x0" in worker

with zipfile.ZipFile(apk) as z:
    assert z.testzip() is None
    names = z.namelist()
    assert len(names) == len(set(names)), "Duplicate APK archive entry"
    built_dex = {p.name: p for p in (jar.parent / "dex").glob("classes*.dex")}
    packed_dex = {n for n in names if re.fullmatch(r"classes\d*\.dex", n)}
    assert built_dex and packed_dex == set(built_dex)
    for name in packed_dex:
        assert z.read(name) == built_dex[name].read_bytes(), "APK DEX differs from local build"
    expected_libs = set()
    for abi, machine in (("arm64-v8a", 183), ("x86_64", 62)):
        for lib in ("libspark_quickjs_jni.so", "libspark_calculator_jni.so"):
            path = f"lib/{abi}/{lib}"
            expected_libs.add(path)
            data = z.read(path)
            assert data == (root / "app/src/main/jniLibs" / abi / lib).read_bytes()
            assert z.getinfo(path).compress_type == zipfile.ZIP_STORED
            assert data[:6] == b"\x7fELF\x02\x01"
            assert struct.unpack_from("<H", data, 18)[0] == machine
            offset = struct.unpack_from("<Q", data, 32)[0]
            stride, count = struct.unpack_from("<HH", data, 54)
            alignments = [
                struct.unpack_from("<Q", data, p + 48)[0]
                for p in range(offset, offset + stride * count, stride)
                if struct.unpack_from("<I", data, p)[0] == 1
            ]
            assert alignments and min(alignments) >= 0x4000, f"Unexpected ELF load alignment {path}"
    assert {n for n in names if n.startswith("lib/") and n.endswith(".so")} == expected_libs
    for source in (root / "app/src/main/assets").rglob("*"):
        if source.is_file():
            path = source.relative_to(root / "app/src/main").as_posix()
            assert z.read(path) == source.read_bytes(), f"Asset drift: {path}"
print(f"PASS package/signature/version {package} {version} ({code}); manifest, DEX build outputs, assets, both native ABIs")
PY
sha256sum "$jar" "$candidate"
