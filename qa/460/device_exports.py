"""Read-only validation of two signed offline game exports from one device."""
import argparse
import base64
import hashlib
import os
from pathlib import Path
import re
import subprocess
import zipfile


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def verify(path, sdk):
    require(path.is_file() and path.stat().st_size <= 4194304, "Expected a small offline APK")
    result = subprocess.run([sdk/"apksigner", "verify", "--verbose", "--print-certs", path],
                            capture_output=True, text=True, timeout=30, check=True).stdout
    require("Verified using v2 scheme (APK Signature Scheme v2): true" in result, "v2 missing")
    signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})$", result, re.M)
    require(len(signers)==1, "Expected one signer")
    info = subprocess.run([sdk/"aapt", "dump", "badging", path],
                          capture_output=True, text=True, timeout=15, check=True).stdout
    package = re.search(r"^package: name='dev\.monolith\.offline\.p([a-f0-9]{16})'",info,re.M)
    require(package and "uses-permission" not in info, "Unexpected package or permissions")
    ident = package[1]
    require("launchable-activity: name='dev.monolith.offline.demo.Offline'" in info, "Activity missing")
    with zipfile.ZipFile(path) as archive:
        require(archive.namelist()==["AndroidManifest.xml","classes.dex","assets/game.html"],"Unexpected APK contents")
        require(all(0 < i.file_size <= 1048576 for i in archive.infolist()), "Unexpected entry size")
        assets=Path(__file__).resolve().parents[2]/"app/src/main/assets/monolith"
        template=base64.b64decode((assets/"manifest.b64").read_bytes())
        for old,new in (("offline.p"+"0"*16,"offline.p"+ident),("Monolith 000000","Monolith "+ident[:6])):
            template=template.replace(old.encode("utf-16le"),new.encode("utf-16le"))
        require(archive.read("AndroidManifest.xml")==template,"Manifest mismatch")
        require(archive.read("classes.dex")==base64.b64decode((assets/"runtime.b64").read_bytes()),"Runtime mismatch")
        game=archive.read("assets/game.html")
        require(game.decode("utf-8").strip(), "Empty game")
        return ident,signers[0],hashlib.sha256(game).hexdigest()


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("first",type=Path)
    parser.add_argument("edited",type=Path,nargs="?")
    args=parser.parse_args()
    sdk=Path(os.environ["LUMEN_TOOLCHAIN"])/"sdk/android-15"
    original=verify(args.first.resolve(),sdk)
    print("PASS signed offline APK",original[0],original[2])
    if args.edited:
        updated=verify(args.edited.resolve(),sdk)
        require(original[:2]==updated[:2],"Package or signer changed")
        require(original[2]!=updated[2],"Bundled HTML did not change")
        print("PASS same package and certificate, edited HTML",updated[2])
