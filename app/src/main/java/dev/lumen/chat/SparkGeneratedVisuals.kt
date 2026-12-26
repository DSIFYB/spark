package dev.lumen.chat

/**
 * Default visual language for AI-created, non-document UI. Style is guidance,
 * never an authority to alter data, geometry, source files or renderer scope.
 * The app-owned iframe variables follow the actual native light/dark palette.
 */
internal object SparkGeneratedVisuals {
    private const val PREFIX = "Spark visual defaults (only when the user has not requested a different design): "
    const val ANSWER = PREFIX +
        "Only style visual or tabular content actually needed; do not add extra visuals or change a requested exact answer format. Use compact, flat visual hierarchy, neutral graphite/silver, restrained amber-red only for meaningful highlights, and readable native-style tables with short headers, units and exact numeric data. Avoid decorative emoji, gradients, neon, glass, nested cards, duplicated titles and excessive padding. Preserve meaning, requested colors, content and functional controls."
    const val INLINE = PREFIX +
        "Widget MUST use Spark chrome: body/canvas transparent, NOT an opaque card. For nonsemantic controls/backgrounds use var(--spark-surface), var(--spark-ink), var(--spark-line), var(--spark-accent), var(--spark-accent-ink); do not redefine these host vars. For example button background:var(--spark-accent), color:var(--spark-accent-ink); panel border:1px solid var(--spark-line). Real emphasis only var(--spark-highlight). No hard-coded blue/violet panels, gradients/glow, nested cards, huge titles or extra decoration. Only user-requested colors or genuinely distinct data-series colors override. Exact fallbacks dark: bg #141517, surface #1E2022, ink #F3F4F6, muted #B3B7BD, line #303236, action #F1F2F3, action ink #141517, highlight #FF765E; light: #F7F8F9, #FCFCFD, #131416, #53575C, #DFE1E4, #18191B, #F9FAFB, #B7361E. SVG export use self-contained explicit fallbacks/currentColor, no CSS @media. Use 8/12/16px gaps, 14px control radius, system-ui sans, 13–16px labels, 48px controls. Keep data, units, aspect ratio, responsive input layout and reduced motion exact."
    const val STANDALONE = PREFIX +
        "For a new visual website or UI (not a document), keep flat graphite/silver surfaces, clear type hierarchy, subtle separators, soft 14px controls, 8/12/16px spacing and one meaningful accent. Dark palette #141517/#1E2022/#F3F4F6, muted #B3B7BD, line #303236, highlight #FF765E; light #F7F8F9/#FCFCFD/#131416, muted #53575C, line #DFE1E4, highlight #B7361E. Provide readable responsive controls and reduced motion. Avoid ornamental gradients, neon, nested panels and decoration without purpose. Never overwrite an existing theme, brand, artwork, supplied source or explicitly requested style. Preserve exact functionality and data."

    private val visualUi = Regex("""(?iu)(?<![\p{L}\p{M}])(?:сайт\p{L}*|веб[- ]?страниц\p{L}*|веб[- ]?приложени\p{L}*|графический\s+интерфейс\p{L}*|пользовательский\s+интерфейс\p{L}*|дашборд\p{L}*|виджет\p{L}*|website\b|web\s+(?:page|app)\b|dashboard\b|visual\s+UI\b|user\s+interface\b|widget\b)(?![\p{L}\p{M}])""")
    private val visualAction=Regex("""(?iu)(?:^|[\s,;])(?:созда\p{L}*|сдела\p{L}*|собер\p{L}*|реализу\p{L}*|разработа\p{L}*|нарису\p{L}*|диза[йи]н\p{L}*|create|make|build|design|implement|develop)(?![\p{L}\p{M}])""")
    fun requestsVisualUi(raw:String):Boolean=raw.take(12_000).let{visualUi.containsMatchIn(it)&&visualAction.containsMatchIn(it)}

    private fun hex(value:Int)="#"+(value and 0xffffff).toString(16).padStart(6,'0').uppercase(java.util.Locale.ROOT)

    fun variables(dark:Boolean):String {
        val p=SparkDesignTokens.palette(dark)
        return listOf("bg" to p.bg,"surface" to p.surface,"soft" to p.soft,"line" to p.line,"ink" to p.ink,
            "muted" to p.muted,"accent" to p.accent,"accent-ink" to p.accentInk,"highlight" to p.highlight,
            "quiet-highlight" to p.quietHighlight).joinToString(""){(key,value)->"--spark-$key:${hex(value)};"}
    }
    /** Low specificity defaults; authored user CSS can override them without
     * !important. Never recolor SVG shapes, images, canvas or authored series. */
    fun css(dark:Boolean):String = ":root{${variables(dark)}}" +
        ":where(body){font-family:system-ui,sans-serif;font-size:16px;font-weight:460;line-height:1.42;}" +
        ":where(button,select,input[type=button],input[type=submit]){color:var(--spark-ink);background:var(--spark-surface);border:1px solid var(--spark-line);border-radius:14px;padding:8px 12px;}" +
        ":where(input:not([type=hidden]):not([type=range]):not([type=checkbox]):not([type=radio]):not([type=button]):not([type=submit]),textarea){color:var(--spark-ink);background:var(--spark-surface);border:1px solid var(--spark-line);border-radius:14px;padding:8px 12px;}" +
        ":where(table){border-collapse:collapse;font-variant-numeric:tabular-nums;}" +
        ":where(th,td){text-align:start;border-bottom:1px solid var(--spark-line);padding:8px;}" +
        ":where(th){color:var(--spark-muted);font-weight:620;}" +
        ":where(output){font-variant-numeric:tabular-nums;}"
}
