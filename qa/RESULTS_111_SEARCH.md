# Spark 1.0.11 search planning QA

User wanted the model itself to form search-engine queries, not send user messages verbatim.

- Independent actual production model transport and keyless MCP mock wire suite: 10/10 groups passed (ordinary Chat and permanent Agent, explicit natural search vs no search, malformed/private/raw/unrelated/over-budget plan refusal, user-facing clarification, privacy and prohibited trigger, HTTP failure and cancellation, exact initial Work plan, missing/unsafe Work query, stop/quota, explicit matching resume or new topic within budget). Evidence dedup ≤30.
- Work Internet actual runner and repository suite 7/7 groups passed: explicit model-generated query after checkpoint, no implicit search from file or quoted text, no raw fallback, checked source footer, local-only resume, shared evidence for actual optional helper, failure/stop/quota. Actual docx, md, json artifacts (no external provider).
- All 32 static UI/source checks pass on the final source at check time; source gate verifies exact frozen selected model/provider, strict validated model-authored query and no raw forwarding/provider auto switch.
- No real Lachuga, paid request, live Internet provider or physical Samsung in QA. The user's previous screenshot in 1.0.9 showed one successful search and nine sources; that is not evidence that new model plan generation is always compatible with every user API model.

Final full SDK35 build, D8 conversion, APK assembly/signing and distribution gate PASS. Source stamps matched before and after compilation. Package dev.lumen.chat.preview, versionCode 21/1.0.11-beta, previous certificate retained. APK SHA256 909db5b86f960137f4b8c13c2c4a39dbdd2f71f9ea88cc1b1185cd52af8bf23e.
