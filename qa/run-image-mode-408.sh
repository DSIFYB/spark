#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?exact 4.0.7 JAR}")
B=$(realpath "${2:?exact candidate JAR}")
R=$(realpath -m "${3:?output directory}")
PVT=${4:-}
if [[ -n "$PVT" ]]; then PVT=$(realpath "$PVT"); fi
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p "$R"; R=$(mktemp -d "$R/run.XXXXXXXX")
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
compile(){
 local app=$1 target=$2 source=$3
 java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
   -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$app" -classpath "$app:$CP" \
   qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$source" -d "$target"
}
# Reuse the unchanged actual baseline worker fixture: start with a real mock
# generated PNG, then its actual color edit, then the short failing framing turn.
python3 - "$R/BaselineFraming408.kt" <<'PY'
import pathlib,sys
old=pathlib.Path('qa/jvm/ImagePolite407Checks.kt').read_text()
prefix=old[:old.index('fun main(args:Array<String>){')]
main='''fun main(args:Array<String>){
    val root=File(args[0]).apply{mkdirs()};val f=Fixture407(root)
    val initial=f.makeOrigin()
    val color="поменяй цвет куртки на белый"
    val (after,_)=f.edited(initial,color,f.run(initial,color))
    val reopened=f.reopen(after.id)
    val framing=args.getOrNull(1)?.let{File(it).readText().trim()}?:"сделай его в полный рост"
    check(SparkImageIntent.forTurn(reopened,reopened.messages+ChatMessage("user",framing))==null)
    val result=f.run(reopened,framing)
    check(result.models==1&&result.posts.isEmpty()&&result.editCalls==0&&result.stored.messages.last().text==plaintextRefusal)
    check(result.stored.messages.count{it.generatedImage!=null}==2)
    File(root,"framing-legacy-id").writeText(result.stored.id)
    println("REPRO exact 4.0.7: initial PNG + actual color edit, reopened short framing turn fell to 1 Chat and 0 image POST; two old PNGs retained")
}
'''
pathlib.Path(sys.argv[1]).write_text(prefix+main)
PY
sha256sum "$A" "$B"
compile "$A" "$R/baseline.jar" "$R/BaselineFraming408.kt"
compile "$B" "$R/candidate.jar" qa/jvm/ImageMode408Checks.kt
java -Xmx256m -cp "$R/baseline.jar:$A:$CP" dev.lumen.chat.BaselineFraming408Kt "$R/synthetic"
java -Xmx256m -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImageMode408ChecksKt "$R/synthetic"
if [[ -n "$PVT" ]]; then
 PRIV=$(mktemp -d "$R/private.XXXXXXXX"); trap 'rm -rf "$PRIV"' EXIT
 java -Xmx256m -cp "$R/baseline.jar:$A:$CP" dev.lumen.chat.BaselineFraming408Kt "$PRIV" "$PVT"
 java -Xmx256m -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImageMode408ChecksKt "$PRIV" "$PVT"
fi
echo 'PASS actual worker/store pair, no live API'
