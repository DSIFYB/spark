#!/usr/bin/env bash
# Single frozen candidate and actual test document data. Independent host
# acceptance only: no user files, physical Samsung or live Lachuga.
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
jar="$(realpath "${1:?exact candidate JAR}")"
apk="$(realpath "${2:?exact candidate APK}")"
stable="$(realpath "${3:?2.8.0 stable APK}")"
expectedJar="${4:?candidate JAR digest}"
expectedApk="${5:?candidate APK digest}"
verifyHashes(){ printf '%s  %s\n%s  %s\n' "$expectedJar" "$jar" "$expectedApk" "$apk" | sha256sum -c; }
verifyHashes
fail=0
bash "$qa/run-long-docs.sh" "$jar" candidate || fail=$((fail+1))
bash "$qa/run-reasoning-slider.sh" "$jar" || fail=$((fail+1))
bash "$qa/verify-apk.sh" "$apk" "$jar" "$stable" 50 || fail=$((fail+1))
verifyHashes
printf 'Independent document gate failures: %s\n' "$fail"
((fail==0))
