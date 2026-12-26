# Spark 1.1.0 — compact UI and behavior acceptance

## What this gate means

The user reported oversized Chat/Work switching, reasoning controls, journal modal and composer on Samsung; repeated actions, unfinished features and inconsistent animations were already identified. Those reported phone observations are regression targets, not a new screenshot or a fresh physical-device run. Baseline source at the start of this release already has a 148dp capped mode switch, 48dp touch targets, two-destination 48dp navigation, and per-chat draft/job ownership. It also has extra stacked labels, independent modal layouts, and controls that compete for narrow width. Measure the revised app, don't equate a reduced background shape with a smaller touch target.

**Required device configurations:** 320dp / 360dp / approximately 411dp width, light/dark, font scale 1.0 / 1.3 / 2.0. Include portrait, landscape or split width, IME open/closed, animation scale 0 and normal; use an actual disposable emulator or the owner's Samsung, never a production installation just for QA. The available cloud SDK has Android 35/platform tools, but no installed emulator executable, Android system image, KVM or physical device. Until an Android target is available, source assertions and pure JVM checks are separate evidence and visual rows remain **not device-verified**.

## Visual and interaction matrix

| Screen / state | Actual action and measurement | Acceptance (device) |
|---|---|---|
| Ordinary Chat header and Work header | Launch a new chat, switch Chat/Work from the same top location, open an old chat. Dump full visible targets. | Ordinary 1x portrait header ≤64dp at width ≥348dp; same alignment and hierarchy; icon controls ≥48×48dp. At narrower widths or large font, wrap/expand where necessary, not overlapping. No mode chooser before new-chat entry; no unnecessary second heading. |
| History / projects | Open drawer from either mode; project button above history search; pin/rename/delete one old chat while another streams. | Projects first, search and current item reachable one-handed; rows ≥48dp. Work and Chat are in one coherent list, exact item actions and only the active item's delete is guarded. Dismissing drawer returns to same chat/scroll, no model restart. |
| Chat composer | Type 1 line then 5 lines; attach a file; set Study/skill; open reasoning; open globe; read older answer; IME open/closed. | At 1x empty composer target roughly ≤110dp content chrome plus ≤48dp bottom nav, and adequate visible conversation. Critical buttons no overlap or hidden send/stop, ≥48dp. At 320dp/2x let choices reflow/scroll instead of squeezing labels into unreadable text; long text wraps. Nonessential badges must not steal typing space. No visible skill instruction appended to message. |
| Bottom navigation | Open Agent and return to Chats both from idle and during other work. | Two destinations only, ≥48dp each, no giant selection pill, no third placeholder; one tap to destination. IME treatment must keep typing/send reachable. |
| Live ordinary Chat/Agent work | Start real/mock model generation; verify stages, send to second chat, navigate/settings and return, stop only one. | Compact in-place activity/status based on actual model or tool events; no internal API transport chatter or made-up steps. Status does not rebuild composer or pull user from earlier message. Other chat independent; stop exact request; no success animation for cancellation/failure. |
| Work compose/detail/progress | Ask for DOCX/PDF/MD in one message, explicit helper and level; add fifth requirement mid-run. Explore progress/result/files, stop, explicit resume. | Same chat metaphor and simple composer. No output-format chooser/confirmation before ordinary work; no separate continue tap after completed task if composing a new instruction. Current truthful stage visible; longer journal collapsed/in-place or bounded scroll, not a giant command log. Actual files stay attached and persisted, helper status and exact task visible; completed work retained. |
| Agent identity | Enter Agent from Chats, type, send, complete/fail/stop. Resize/reopen during job. | Familiar black/white original mascot distinct from Work; concise identity, not full-page decoration. Real accepted/success event produces only one brief appropriate reaction; no historical replay when reopening. Motion stops when offscreen, paused, reduced/system animations disabled. |
| Agent memory and alarm | Open deliberate notes and add/edit/delete; schedule Sunday 11:00 or near-future test alarm. | Compact accessible rows/forms, clear permission/actual status and explicit stop/delete. No external Clock indirection; permission/reboot/time-zone/actual-app registration behavior proven separately. Note changes apply only to Agent scope. |
| Settings root and detail | Navigate model, behavior, temperature, context, motion, theme, answer font/size. Rotate/open/cancel/switch unrelated screen while job runs. | One readable heading, consistent monochrome palette/spacing/icon weight; tappable groups ≥48dp, no repeated meaningless symbols. A control's visual thumb may be small, but hit region ≥48dp. Current value shown; responsive scroll sheet bounded by available viewport (scrolled footer reachable), no hidden saves/reset or quantization on open/cancel. Answer size preview changes live without altering saved setting before commit. Reasoning options reflect actual declared model capabilities; no oversized slider when a simple chooser serves. |
| Skill/Study | Choose, preview/edit, select explicitly, remove chip, return/rotate. | Compact label/chip, full explanation only on detail view; no duplicate prompt in composer. Selection metadata persists per chat, actual model receives chosen instruction separately only when sending. No automatic charge. |
| Weather/route/calculator | Ask natural city-qualified weather, route and arithmetic from ordinary Chat/Agent/Work where supported; no manual tool picker. | Typed real-data weather/route card or exact local arithmetic in place; accessible concise labels, no fake data or wrong city. Cards fit width, source/provenance accessible. Clarification only when actually needed. |
| Math/Markdown/inline HTML | Long fraction, matrices, table, answer–interactive–answer, rotate/read older responses; tap interactive, close. | Long data stays inside viewport; deliberate horizontal scroll inside wide math/table only, not whole chat. Formula symbols readable at chosen font, text not clipped or raw HTML while generating. Inline widget appears at correct position; full source shown only by explicit request. No UI freeze or hidden network/file bridge. |
| Workspace/exports/arena | Open locally generated files, select export, cancel chooser; compare 2–3 models, rotate while active. | Consistent headings/rows, large hit targets, preview scroll, no clipping. Export only requested actual artifact, no silent external sharing. Arena selection remains exact and no automatic paid replay. |

### Measurements, not visual guesses

`qa/verify_ui_dump_1100.py` reads a saved UIAutomator XML snapshot. Supply real viewport pixel dimensions and display density, explicit exact text/content-description targets, optional compact header span, and prohibited labels. It finds the actionable ancestor for an icon's descriptive child, checks each named visible target at least 48dp x 48dp, viewport containment, independent-target overlap, and vertical group span. Android dump bounds can be clipped by scroll/IME, and TouchDelegate or custom drawing may not be observable; resolve those cases manually. A pass establishes those geometric properties of the captured hierarchy only, not typography, contrast, smoothness or behavior.

At each device state, preserve a screenshot and dump locally; do not capture API credentials or personal chats. Use a clean synthetic task and the app's local UI. Example command:

```bash
python3 qa/verify_ui_dump_1100.py chat.xml --density 3 --viewport 1080 2400 \
  --target 'История чатов' --target 'Новый чат' --target 'Отправить' \
  --max-span 64 'История чатов' 'Новый чат'
```

Use the actual final labels from the screen. Type a harmless synthetic draft before measuring Send so it is enabled; never submit it merely for geometry. A synthetic XML verifier self-test is available without Android: `python3 qa/test_ui_dump_1100.py`.

### Nonvisual regressions to run on final checkout

1. Signed APK/package/version/permissions/certificate and complete Kotlin compile (root).
2. Independent model/MCP wire planner + Work internet: no raw forwarding/private scope, genuine snippets, ordinary ≤30 URLs, no paid automatic retry.
3. Real Work document bytes/OOXML, helper/update/resume, lifecycle tombstones/artifact preservation; synthetic matrix/integral 108,984-character source and exact page-break encoding.
4. App-owned alarm timing/ledger/reboot/scope, typed qualified Buzuluk weather, local calculator evidence across modes, exact permission return.
5. Parallel generation/Work/arena lease, durable draft and chat/project pin/revision, per-chat selected skills and Agent-only note store.
6. Sliders/temperature/answer preview + mascot/geometry/math/table/loaded-widget logic and **all** current `qa/ui_*checks.py` source assertions.

Do not announce a physical Samsung pass from compiler/JVM/source tests or a static mockup.
