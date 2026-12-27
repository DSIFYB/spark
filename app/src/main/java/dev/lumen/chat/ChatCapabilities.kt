package dev.lumen.chat

import java.util.Locale

/** Send ephemeral client capability metadata only for an interaction the user actually requests.
 * Ordinary chats keep their existing prompts. This is applied before context budgeting, never
 * to stored history/drafts or to workspace/file requests. No provider tools are implied.
 */
internal object ChatCapabilities {
    private const val INLINE_HINT = "\n\n[Lumen client capability: the app automatically displays a fenced ```lumen-widget block containing HTML as the live widget directly in this chat. Use the reserved lumen-widget fence for the live widget, not a regular html code fence. For ordinary interactive answers, give a short relevant explanation first, then one complete live widget block, then a concise interpretation or conclusion that helps the user understand what changing the controls means. For an explicit widget-only, graphic-only or no-prose request, return exactly one complete block and no other text. Do not tell the user to save/open an HTML file or browser or mention code/preview. Self-contained HTML, inline CSS/JS, responsive touch controls, no external resources or network. For 3D on a phone support one-finger drag with Pointer Events for rotation, pinch or labelled accessible + / − controls for zoom, and reset. Do not rely on mouse/wheel/hover or describe desktop controls as the only option. Keep controls in normal document flow in a wrapping layout, separated from the diagram. For dynamic SVG geometry, use an explicit fitting viewBox that includes every shape and label at all slider extremes, preserve aspect ratio, keep the drawing inside its own viewport (overflow hidden), and recompute bounds when geometry changes. Use the same SVG coordinate units for the viewBox and every shape (including any scaled geometry). Never draw over labels, sliders or buttons. Avoid fixed oversized drawing widths and absolute overlays across controls. Seamless chat content: transparent background, body margin 0, full available width, compact intrinsic height (not 100vh), no outer card/border/header. Use neutral adaptive colors with CSS prefers-color-scheme (light/dark), keep requested labels and live values readable.]"

    // Explicit Unicode word boundaries work the same on Android ICU and desktop JVM.
    private const val B = "(?:(?<![\\p{L}\\p{M}\\p{N}_])(?=[\\p{L}\\p{M}\\p{N}_])|(?<=[\\p{L}\\p{M}\\p{N}_])(?![\\p{L}\\p{M}\\p{N}_]))"
    private val explicit = Regex("(?:${B}и?нтерактив\\p{L}*${B}|${B}interactive${B}|交互式?|互动式?)")
    // Explicit, short noun phrases need no imperative: "интерактивную пирамиду 3д".
    // Anchor the entire phrase; explanations, quotes, translations and code requests
    // must not gain executable presentation from an incidental adjective.
    private val spatial=Regex("""^\s*(?:и?нтерактивн\p{L}*|interactive)\s+(?:(?:3[дd]|тр[её]хмерн\p{L}*)[-\s]+)?(?:пирамид\p{L}*|куб(?:а|ик\p{L}*)?|сфер\p{L}*|конус\p{L}*|цилиндр\p{L}*|призм\p{L}*|pyramid|cube|sphere|cone|cylinder|prism)(?:\s+(?:3[дd]|в\s+3[дd]))?\s*[.!]?\s*$""")
    fun spatialRequest(text:String)=text.length<=160&&spatial.matches(text.lowercase(Locale.ROOT))
    fun explicitInteractive(text:String):Boolean {
        val query=text.take(12_000).lowercase(Locale.ROOT)
        return isExplicitRequest(query)&&!suppressWidget(query)&&
            (explicit.containsMatchIn(query)||widgetWord.containsMatchIn(query)||controls.containsMatchIn(query)||dynamic.containsMatchIn(query))
    }
    private val controls = Regex("(?:${B}ползун(?:ок|к\\p{L}*)${B}|${B}слайдер\\p{L}*${B}|${B}slider${B}|滑块|滑动条)")
    private val dynamic = Regex("(?:${B}с\\s+измен(?:яем\\p{L}*|ением)${B}|${B}мож(?:но|ет|ешь|ем)\\s+(?:сам\\p{L}*\\s+)?(?:менять|изменять|регулировать|двигать)${B}|${B}мог(?:у|ли)?\\s+(?:сам\\p{L}*\\s+)?(?:менять|изменять|регулировать|двигать)${B}|${B}(?:adjustable|changeable|draggable)${B}|可调节|可拖动)")
    private val create = Regex("(?:${B}(?:покаж\\p{L}*|сдела\\p{L}*|созда\\p{L}*|нарису\\p{L}*|постро\\p{L}*|сгенер\\p{L}*|вывед\\p{L}*|добав\\p{L}*|визуализир\\p{L}*|хочу|дай|show|make|create|generate|draw|build|give|plot)${B}|展示|显示|制作|创建|生成|画一个)")
    private val namedWidget = Regex("^\\s*(?:интерактивн\\p{L}*|interactive|交互式?|互动式?)\\s*(?:круг\\p{L}*|окружност\\p{L}*|график\\p{L}*|диаграмм\\p{L}*|схем\\p{L}*|модел\\p{L}*|симуляци\\p{L}*|калькулятор\\p{L}*|виджет\\p{L}*|circle|graph|chart|simulation|diagram|calculator|widget|圆|图|模拟|计算器)${B}")
    private val noWidget = Regex("(?:${B}без\\s+интерактив\\p{L}*${B}|${B}не\\s+(?:(?:надо|нужно|делай|создавай|показывай)\\s+)?интерактив\\p{L}*${B}|${B}интерактив\\p{L}*\\s+не\\s+нуж\\p{L}*${B}|${B}non[- ]interactive${B}|${B}no\\s+interactiv\\p{L}*${B}|不要交互|非交互)")
    private val definition = Regex("^\\s*(?:что\\s+(?:такое|значит)|почему|как\\s+(?:сделать|создать|реализовать|написать|работает)|объясни\\s+(?:что|зачем)|(?:сделай|дай)\\s+перевод|переведи|what\\s+(?:is|does|are)|why${B}|how\\s+to|translate${B}|什么是|为什么|翻译)")
    private val edit = Regex("(?:${B}(?:добав\\p{L}*|убер\\p{L}*|исправ\\p{L}*|измени\\p{L}*|поменя\\p{L}*|замен\\p{L}*|увелич\\p{L}*|уменьш\\p{L}*|сдвин\\p{L}*|add|remove|fix|change|replace|increase|decrease|move)${B}|添加|删除|修改|调整)")
    // Code/file requests remain ordinary answers even if the code itself is interactive.
    // Strip only negated source phrases before applying these positive patterns.
    private val sourceRequest = Regex("(?:${B}(?:напиш\\p{L}*|покаж\\p{L}*|вывед\\p{L}*|дай|пришл\\p{L}*|сдела\\p{L}*|созда\\p{L}*|write|show|give|send|generate|create|return)${B}\\s+(?:(?:мне|сам|самого|исходный|полный|готовый|the|me|complete|full|source|html|css|js|javascript)\\s+|(?:html|css|js|javascript)-){0,5}(?:код\\p{L}*|исходник\\p{L}*|code|source|sourcecode)${B}|(?:html|css|js|javascript)[- ]+(?:код\\p{L}*|исходник\\p{L}*|файл\\p{L}*|страниц\\p{L}*|сайт\\p{L}*|file|page|source|code)${B}|${B}(?:файл\\p{L}*|страниц\\p{L}*|сайт\\p{L}*|file|page)\\s+(?:на\\s+|in\\s+)?html${B}|源代码|源文件|html代码)")
    // Consume a negated code phrase in full, including its format/adjectives.
    // Do not suppress a separate affirmative source/file request in the same turn.
    private const val CODE_MODIFIERS = """(?:(?:мне|сам(?:ого)?|исходн\p{L}*|полн\p{L}*|готов\p{L}*|the|me|complete|full|raw|source|html|css|js|javascript|svg)[\s-]+){0,5}"""
    private const val CODE_NOUN = """(?:код\p{L}*|исходник\p{L}*|code|source|sourcecode)"""
    private val noCode = Regex("""(?:${B}(?:без\s+|не\s+(?:(?:надо|нужно)\s+)?(?:показывай|показывать|показать|присылай|присылать|пиши|писать|выводи|выводить|вывести)\s+|а\s+не\s+|не\s+(?=код\s*,?\s+а\s+интерактив))$CODE_MODIFIERS$CODE_NOUN$B|${B}(?:no\s+|without\s+|(?:do\s+not|don['’]t)\s+(?:show|display|send|write|output|return|include|give)\s+|not\s+)$CODE_MODIFIERS$CODE_NOUN$B|不需要代码)""")
    private val chatEmbed = Regex("""(?:прямо\s+(?:в\s+чате|здесь)|в\s+(?:самом\s+)?чате|внутри\s+чата|не\s+(?:сохранять|открывать)\s+(?:файл|браузер)|right\s+here|in\s+(?:this\s+)?chat|在聊天中)""")
    private val widgetWord = Regex("""(?:${B}виджет\p{L}*${B}|${B}widget${B}|小组件)""")
    private val shortWidget = Regex("""^\s*(?:интерактив(?:ный|ная|ное|ные)?|нтерактив(?:ный|ная|ное|ные)?|interactive(?:\s+widget)?)\s*[.!?]*\s*$""")
    private val interactiveObject = Regex("""^\s*(?:и?нтерактивн\p{L}*|interactive)\s+(?:таблиц\p{L}*|карт\p{L}*|визуализаци\p{L}*|симуляци\p{L}*|анимаци\p{L}*|тренаж[её]р\p{L}*|сцен\p{L}*|тест\p{L}*|схем\p{L}*|table|map|visualization|animation|simulation)${B}""")
    private val explicitCode = Regex("""(?:${B}(?:напиш\p{L}*|покаж\p{L}*|вывед\p{L}*|дай|пришл\p{L}*|сдела\p{L}*|созда\p{L}*|write|show|give|send|generate|create|return)${B}\s+(?:(?:мне|сам|самого|исходный|полный|готовый|the|me|complete|full|source|html|css|js|javascript)\s+|(?:html|css|js|javascript)-){0,5}(?:код\p{L}*|исходник\p{L}*|code|source|sourcecode)${B}|${B}(?:только|сам|исходный)\s+(?:код|исходник)${B}|${B}(?:only|raw)\s+(?:source\s+)?code${B}|(?:html|css|js|javascript)[- ]+(?:код\p{L}*|исходник\p{L}*|source|code)${B}|源代码|源文件|html代码)""")
    private val repair = Regex("""(?:просто\s+код|вместо\s+интерактив\p{L}*|не\s+(?:показывай|присылай|выводи)\s+код|чтобы\s+работало\s+(?:здесь|в\s+чате)|не\s+работает\s+интерактив\p{L}*)""")
    private fun requestsSource(text:String):Boolean{
        val positive=noCode.replace(text," ")
        if(svgSource.containsMatchIn(positive))return true
        if(!sourceRequest.containsMatchIn(positive)&&!explicitCode.containsMatchIn(positive))return false
        if(explicitCode.containsMatchIn(positive))return true
        // "HTML page directly in chat" requests a live display, not a file.
        return !(chatEmbed.containsMatchIn(positive)&&(explicit.containsMatchIn(positive)||widgetWord.containsMatchIn(positive)||dynamic.containsMatchIn(positive)))
    }
    private val draw = Regex("(?:${B}(?:нарису\\p{L}*|рисуй|изобраз\\p{L}*|начерт\\p{L}*|draw|plot|illustrate)${B}|画一个|绘制)")
    private val graphic = Regex("(?:${B}(?:svg|рисунок|рисунк\\p{L}*|черт[её]ж\\p{L}*|схем\\p{L}*|график\\p{L}*|диаграмм\\p{L}*|круг\\p{L}*|окружност\\p{L}*|diagram|chart|graph|circle|drawing|illustration)${B})")
    private val noDraw = Regex("(?:не\\s+(?:рисуй|рисова\\p{L}*|надо\\s+рисовать)|(?:do not|don't)\\s+draw)")
    private val svgSource = Regex("(?:${B}svg[- ]+(?:код\\p{L}*|исходник\\p{L}*|code|source)${B}|${B}(?:код\\p{L}*|исходник\\p{L}*|source|code)\\s+(?:на\\s+|in\\s+)?svg${B})")
    private fun drawing(text:String):Boolean=!noDraw.containsMatchIn(text)&&
        (draw.containsMatchIn(text)||create.containsMatchIn(text)&&graphic.containsMatchIn(text)&&
            !Regex("(?:график\\s+(?:занятий|работы|смен|пар)|расписание|work\\s+schedule|timetable)").containsMatchIn(text))
    private fun suppressWidget(text:String):Boolean{
        val lower=text.take(12_000).lowercase(Locale.ROOT)
        return requestsSource(lower)||noWidget.containsMatchIn(lower)&&!drawing(lower)
    }
    /** Explicit source or no-interactive instructions override even a model's
     * reserved marker. Retained canonical widgets otherwise remain self-describing. */
    @JvmStatic fun sourceOnly(messages:List<ChatMessage>):Boolean=
        messages.lastOrNull()?.takeIf{it.role=="user"}?.let{suppressWidget(it.text)}==true

    /** Also used by transient and saved-answer display, always on only this turn's
     * preceding chat history. Follow-up edits inherit a completed interactive answer
     * only from the actual previous turn, never unrelated HTML elsewhere in history. */
    @JvmStatic fun shouldPresentWidget(messages: List<ChatMessage>):Boolean{
        fun requested(index:Int,depth:Int):Boolean{
            val current=messages.getOrNull(index)?.takeIf{it.role=="user"}?:return false
            val lower=current.text.take(12_000).lowercase(Locale.ROOT)
            if(lower.isBlank()||suppressWidget(lower))return false
            if(OptionalNativeChart.requested(messages.subList(0,index+1))||isExplicitRequest(current.text))return true
            if(depth>=6||current.text.length>800||definition.containsMatchIn(lower)||
                !(edit.containsMatchIn(lower)||repair.containsMatchIn(lower)||noCode.matches(lower.trim().trimEnd('.','!','?','…').trimEnd())))return false
            val prior=messages.getOrNull(index-1)?.takeIf{it.role=="assistant"}?:return false
            if(messages.getOrNull(index-2)?.takeIf{it.role=="user"}?.let{suppressWidget(it.text)}==true)return false
            // A new explicit widget marker is self-describing. Legacy HTML requires
            // the actual interactive intent of that prior user turn.
            if(WidgetProtocol.containsCompleteWidget(prior.text,false))return true
            return requested(index-2,depth+1)&&WidgetProtocol.containsCompleteWidget(prior.text,true)
        }
        return requested(messages.lastIndex,0)
    }

    @JvmStatic fun prepare(messages: List<ChatMessage>): List<ChatMessage> {
        OptionalNativeChart.preparedOrNull(messages)?.let{return it}
        if(!shouldPresentWidget(messages))return messages
        val current=messages.last()
        val lower=current.text.take(12_000).lowercase(Locale.ROOT)
        val static=if(drawing(lower)&&(noWidget.containsMatchIn(lower)||!explicit.containsMatchIn(lower)&&!controls.containsMatchIn(lower)&&!dynamic.containsMatchIn(lower)&&!widgetWord.containsMatchIn(lower)))
            " For a static drawing request, generate a complete self-contained SVG inside the reserved fence (xmlns, responsive viewBox, no script/network), without sliders or animation. The client can save the actual SVG." else ""
        return messages.dropLast(1) + current.copy(text = current.text + INLINE_HINT + static)
    }

    private fun isExplicitRequest(raw: String): Boolean {
        val text = raw.take(12_000).lowercase(Locale.ROOT)
        if (definition.containsMatchIn(text)||requestsSource(text))return false
        if(drawing(text))return true
        if(noWidget.containsMatchIn(text))return false
        return spatialRequest(text)||namedWidget.containsMatchIn(text) || interactiveObject.containsMatchIn(text) || shortWidget.containsMatchIn(text) ||
            (create.containsMatchIn(text) && (explicit.containsMatchIn(text) || controls.containsMatchIn(text) ||
                dynamic.containsMatchIn(text)||widgetWord.containsMatchIn(text)&&chatEmbed.containsMatchIn(text)))
    }
}
