#!/usr/bin/env bash
# Pinned public build dependencies; no keys or local private files are downloaded.
set -euo pipefail
PROJECT="$(cd "$(dirname "$0")" && pwd)"
TC="${LUMEN_TOOLCHAIN:-$PROJECT/../spark-toolchain}"
mkdir -p "$TC"/{compiler,sdk,pdf}
cd "$TC"
b=https://repo.maven.apache.org/maven2
get(){ if [[ -s "$2" ]] && awk -v file="$2" '$2==file' "$PROJECT/toolchain-sha256.txt" | sha256sum --quiet -c - 2>/dev/null; then return; fi; curl --fail --location --silent --show-error --retry 2 "$1" -o "$2"; }
get https://dl.google.com/android/repository/platform-35_r02.zip platform.zip
get https://dl.google.com/android/repository/build-tools_r35_linux.zip buildtools.zip
get https://dl.google.com/android/repository/platform-tools_r37.0.4-linux.zip platformtools.zip
get https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.9.35/r8-8.9.35.jar r8.jar
get "$b/org/jetbrains/kotlin/kotlin-compiler-embeddable/2.1.21/kotlin-compiler-embeddable-2.1.21.jar" compiler/compiler.jar
get "$b/org/jetbrains/kotlin/kotlin-stdlib/2.1.21/kotlin-stdlib-2.1.21.jar" compiler/stdlib.jar
get "$b/com/tom-roush/pdfbox-android/2.0.27.0/pdfbox-android-2.0.27.0.aar" pdf/pdfbox.aar
for x in bcprov bcpkix bcutil; do get "$b/org/bouncycastle/${x}-jdk15to18/1.72/${x}-jdk15to18-1.72.jar" "pdf/$x.jar"; done
for dep in 'org/jetbrains/kotlin/kotlin-script-runtime/2.1.21/kotlin-script-runtime-2.1.21.jar' 'org/jetbrains/kotlin/kotlin-reflect/1.6.10/kotlin-reflect-1.6.10.jar' 'org/jetbrains/kotlin/kotlin-daemon-embeddable/2.1.21/kotlin-daemon-embeddable-2.1.21.jar' 'org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar' 'org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.8.0/kotlinx-coroutines-core-jvm-1.8.0.jar' 'org/jetbrains/annotations/13.0/annotations-13.0.jar'; do get "$b/$dep" "compiler/${dep##*/}"; done
get "$b/org/json/json/20250107/json-20250107.jar" api-test-json.jar
sha256sum -c "$PROJECT/toolchain-sha256.txt"
for x in platform buildtools platformtools; do unzip -q -o "$x.zip" -d sdk; done
unzip -q -o pdf/pdfbox.aar -d pdf/extracted
java -cp 'compiler/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -version
