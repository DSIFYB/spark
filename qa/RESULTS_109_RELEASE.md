# Spark 1.0.9 preliminary release checks

Six focused Sol 6.2 xHigh agents resumed the prior in-progress work and independently checked Chat/Agent, navigation, Work, calculator/widgets/math, tools/mascot, and QA/Agent memory. Production sources are frozen for final APK build.

- Chat: 2 new JVM groups + 5 static, 3 generation/navigation, 4 beta static groups and legacy stream suite passed. No raw HTML leak across tested prefixes, exact editable quote and draft targeting; attachments are sent only upon explicit Send. Full isolated SDK35 compile passed.
- Work: 50 executed JVM groups (27 baseline, 12 natural helper, 2 follow-up/study, 6 internet/artifact, 3 helper parser/storage); 9 static scripts / 32 groups; exact final WorkActivity/WorkFollowupContext/WorkspaceRepository SDK35 compile passed. Synthetic provider; physical PDF pagination not checked. Follow-up is a separate editable task, not a merged durable Work thread.
- Navigation: production repository 7 scenarios (corrupt entry isolation and safe recovery); 6 positive and 12 negative alarm grammar cases; 21 temperatures, 78 limit/budget pairs and 128 reasoning subsets; SDK35 compile and source gates passed. Actual Clock may require user to save; no alarm set during test.
- Memory: 7 new + 5 existing actual store/JVM groups; Arena 7 actual runner/state groups (9 window size cases); 27 cross-feature UI source scripts passed, not emulator interaction.
- Math/widget: unified runner exit zero, 23 PASS lines incl SDK35 compile, narrow/table/TeX, exact calculation fixture, real emitted JS under deterministic VM, bundled KaTeX offline. Both included Rust ABI binaries match known release hash; no fresh native or browser run.
- Agent tools: latest isolated SDK35/JVM suite passed: weather and routes, conservative schedule intent, rotation restore/source, 720 mascot reactions, 16 lifecycle, 72 transitions and 27,027 bounded poses. DeepResearch existing seven mocked runner groups and additional zero/partial/result safety checks passed.

These are overlapping local groups, not a count of physical UI tests. No physical Samsung S25 FE, actual Lachuga requests, actual Android Clock installation, live external search/forecast, provider billing, or actual Android PDF pagination confirmed. No new chargeable external services were enabled.

Final full SDK35 Kotlin compilation, D8 conversion, APK assembly/signing and distribution gate passed. Source SHA256 stamps match before/after build (105 files). Exact new permission `com.android.alarm.permission.SET_ALARM` allowed only at 1.0.9+; AgentMemoryActivity non-exported. Package dev.lumen.chat.preview, versionCode 19/1.0.9-beta, preserved prior signing certificate, APK SHA256 f49f12613300d1e088d0a3eefb97469cbd478c1cd84bc8ad1fd7b84fbfc2049b.
