#!/usr/bin/env bash
# Real Word bytes from exact compiled app.jar; external host renderer, not
# Android-native PDF or live-model document generation.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; APP="$(realpath "$1")"; SHA="$2"
C="$T/compiler"; CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
printf '%s  %s\n' "$SHA" "$APP" | sha256sum -c
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/{SparkPolishNaturalFlowDoc,SparkHeadingSpacerChecks}.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.SparkHeadingSpacerChecksKt
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.SparkPolishNaturalFlowDocKt "$OUT"
SOFFICE="${SOFFICE:-/opt/codex/runtimes/codex-primary-runtime/dependencies/bin/override/soffice}"
mkdir -p "$OUT/cache"; XDG_CACHE_HOME="$OUT/cache" "$SOFFICE" -env:UserInstallation=file://"$OUT/lo" --headless --convert-to pdf --outdir "$OUT" "$OUT/natural-flow-261.docx"
pdfinfo "$OUT/natural-flow-261.pdf" | grep -E '^Pages:|^Page size:'
pdftotext -layout "$OUT/natural-flow-261.pdf" "$OUT/extracted.txt"
python3 - "$OUT" <<'PY'
from pathlib import Path
import sys,re,zipfile,xml.etree.ElementTree as ET
p=Path(sys.argv[1]); w='{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
with zipfile.ZipFile(p/'natural-flow-261.docx') as z:
 r=ET.fromstring(z.read('word/document.xml'));b=list(r.find(w+'body')); actual=[]
 for i,x in enumerate(b):
  if x.tag==w+'p' and x.find(w+'pPr/'+w+'keepNext') is not None:
   assert not ''.join(y.text or '' for y in x.iter(w+'t')).strip()
   prev=b[i-1].find(w+'pPr/'+w+'pStyle').get(w+'val');assert prev=='Title' or prev.startswith('Heading')
   assert b[i+1].tag==w+'p' and ''.join(y.text or '' for y in b[i+1].iter(w+'t')).strip()
   spacing=x.find(w+'pPr/'+w+'spacing');assert spacing is not None and spacing.get(w+'line')=='80' and spacing.get(w+'lineRule')=='exact'
   actual.append(i)
 assert len(actual)==14,actual
 print('PASS 14 direct keepNext flags only on intended empty heading/body paragraphs, compact separator spacing')
text=(p/'extracted.txt').read_text();pages=text.split('\f');iflast=pages[-1]
if not iflast.strip():pages.pop()
assert len(pages)>=10 and 'FLOW-END-261' in pages[-1]
heads={f'{i+1}. {x}' for i,x in enumerate(['Цель работы','Ограничения','Подготовка входных данных','Проверка формата','Вычисления','Таблицы','Работа с источниками','Сохранение версий','Обработка ошибок','Контроль результата','Повторная проверка','Передача документа'])}
orphans=[];counts=[]
for i,t in enumerate(pages,1):
 lines=[x.strip() for x in t.splitlines() if x.strip()]
 if lines and lines[-1]==str(i):lines.pop()
 assert lines,('empty page',i)
 counts.append(len(re.findall(r'[\w]+',' '.join(lines))))
 if lines[-1] in heads:orphans.append((i,lines[-1]))
assert not orphans,orphans
assert min(counts[:-1])>50 and counts[-1]>0,counts
print(f'PASS {len(pages)} actual A4 rendered pages, all nonempty; substantive preceding pages {min(counts[:-1])}–{max(counts[:-1])} words, final source conclusion {counts[-1]} words; no orphan section headings; final marker present')
print('Limit: final source has deliberately short conclusion, so legitimate final page may be sparse; this proves serialization/layout, not model writing quality/page promise.')
PY
printf '%s  %s\n' "$SHA" "$APP" | sha256sum -c
