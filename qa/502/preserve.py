"""Preservation from actual 5.0.1, not the pre-rebrand mascot snapshot."""
import hashlib,subprocess,sys,zipfile
from pathlib import Path
base='ccaf454753a3699fabfe357a057a29e3eb71d52dc00c1f3ccba3c7daf6cda8a9'
r=Path(__file__).resolve().parents[2]
def git(*args):return subprocess.check_output(['git',*args],cwd=r)
dirs=['app/src/main/res','app/src/main/assets','app/src/main/jniLibs','vendor','native']
roots=[p for p in (r/'app/src/main/java/dev/lumen/chat').glob('*Mascot*kt')]
paths=[*dirs,*[str(p.relative_to(r)) for p in roots]]
names=set(git('ls-tree','-r','--name-only',base,'--',*paths).decode().splitlines())
actual={str(f.relative_to(r)) for part in dirs for f in (r/part).rglob('*') if f.is_file()}|{str(p.relative_to(r)) for p in roots}
assert names==actual
for n in sorted(names):assert git('show',base+':'+n)==(r/n).read_bytes(),n
png='app/src/main/assets/spark_mascot_alt_c.png';key='assets/spark_mascot_alt_c.png'
with zipfile.ZipFile(sys.argv[1]) as z:
 assert z.namelist().count(key)==1 and z.read(key)==git('show',base+':'+png)
print(f'PASS {len(names)} files match pinned 5.0.1 exactly: resources, assets, fonts, mascot sources, native and vendor. Original mascot PNG exactly once in built APK.')
