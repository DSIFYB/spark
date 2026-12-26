#!/usr/bin/env bash
# Production natural tool parsing, fake geocode/forecast/route only. No internet or paid model.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
S=../app/src/main/java/dev/lumen/chat
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
mkdir -p .tmp
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -cp "$JSON:$TC/sdk/android-35/android.jar:$TC/compiler/stdlib.jar" -d .tmp/spark-tool-intents.jar "$S"/{AgentWeather,AgentWeatherActivity,AgentWeatherJobService,WeatherIntent,WeatherCityRanking,WeatherChatTool,AgentRoute,RouteActivity,RouteIntent,RouteChatTool,RouteChatCardView,Api,Reasoning,Data,ApiWireJson,NativeToolContract,ConfirmedFileCommit,ChatStatePolicy,ApiCall,ApiDeadline,ApiDiagnostics,PartialGenerationJournal}.kt jvm/{WeatherIntentChecks,RouteIntentChecks}.kt
for cls in WeatherIntentChecks RouteIntentChecks; do java -cp ".tmp/spark-tool-intents.jar:$JSON:$TC/sdk/android-35/android.jar:$TC/compiler/stdlib.jar" dev.lumen.chat.${cls}Kt; done
