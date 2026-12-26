package dev.lumen.chat

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Compare models using the user's currently configured API only.
 * No chats, files, memory, web research or settings are sent or modified.
 */
class ArenaActivity : Activity() {
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)

    companion object {
        /** MainActivity checks this immediately before starting paid chat generation. */
        fun hasActiveComparison(): Boolean = ArenaComparisonLease.hasActiveComparison()
    }
    private data class Palette(val bg: Int, val surface: Int, val soft: Int, val line: Int, val ink: Int, val muted: Int, val accent: Int, val paper: Int)
    private data class ResultCard(val status: TextView, val usage: TextView, val response: TextView, val copy: TextView)

    private val ui = Handler(Looper.getMainLooper())
    private val catalogWorker = Executors.newSingleThreadExecutor()
    private lateinit var colors: Palette
    private lateinit var sans: Typeface
    private lateinit var serif: Typeface
    private var darkMode = false
    private var destroyed = false
    private var config: ApiConfig? = null
    private var catalogCall: ApiCall? = null
    private var catalog: List<ModelInfo> = emptyList()
    private val selected = LinkedHashSet<String>()
    private var loadedCatalog = false
    private var catalogEndpoint:String?=null
    private var catalogStatus = "Загружаю модели…"
    private var batch: ArenaBatch? = null
    private var round = 0L
    private val results = LinkedHashMap<String, ArenaResult>()
    private val cards = LinkedHashMap<String, ResultCard>()
    private var promptDraft = ""
    private lateinit var modelSummary: TextView
    private lateinit var catalogMessage: TextView
    private lateinit var chooseButton: TextView
    private lateinit var refreshButton: TextView
    private lateinit var compareButton: TextView
    private lateinit var status: TextView
    private lateinit var resultBox: LinearLayout
    private lateinit var prompt: EditText
    private var chooser: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        catalogStatus = tr("Загружаю модели…", "Loading models…")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        sans = try { Typeface.Builder(assets,SparkDesignTokens.Type.UI_FONT).setFontVariationSettings("'wght' 400").build() } catch (_: Exception) { Typeface.DEFAULT }
        serif = try { Typeface.Builder(assets,"fonts/source-serif.ttf").setFontVariationSettings("'wght' 400").build() } catch (_: Exception) { sans }
        promptDraft = savedInstanceState?.getString("arena_prompt").orEmpty().take(ARENA_MAX_PROMPT_CHARS)
        // A recreated Activity restores only the bounded local selection, never
        // a running paid batch or credentials. Actual catalog validation still
        // happens before the user can launch another explicit comparison.
        selected.addAll(ArenaUiState.restoreSelection(savedInstanceState?.getStringArrayList("arena_selected_models")))
        loadedCatalog = savedInstanceState?.getBoolean("arena_selection_initialized", false) ?: false
        catalogEndpoint=savedInstanceState?.getString("arena_endpoint")
        // The app theme and key are read in the catalog worker, not by opening chats.
        applyTheme("system")
        buildScreen()
        loadCatalog()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("arena_prompt", if (::prompt.isInitialized) prompt.text.toString() else promptDraft)
        outState.putStringArrayList("arena_selected_models", ArrayList(ArenaUiState.restoreSelection(selected.toList())))
        outState.putBoolean("arena_selection_initialized", loadedCatalog)
        outState.putString("arena_endpoint",catalogEndpoint)
        super.onSaveInstanceState(outState)
    }

    /** Geometry-only changes remeasure native views without destroying the paid
     * comparison or its already received answers. No launch or retry here. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        chooser?.takeIf { it.isShowing }?.let(::sizeChooser)
    }

    private fun sizeChooser(dialog: Dialog) {
        val conf=resources.configuration
        val metrics=resources.displayMetrics
        val widthDp=conf.screenWidthDp.takeIf{it>0}?: (metrics.widthPixels/metrics.density).toInt()
        val heightDp=conf.screenHeightDp.takeIf{it>0}?: (metrics.heightPixels/metrics.density).toInt()
        val bounds=ArenaUiState.chooserSize(widthDp,heightDp)
        dialog.window?.setLayout(dp(bounds.widthDp),dp(bounds.heightDp))
    }

    private fun parse(c: String) = Color.parseColor(c)
    private fun applyTheme(theme: String) {
        darkMode = when (theme) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        val palette=SparkVisualStyle.palette(this,darkMode)
        colors=Palette(palette.bg,palette.surface,palette.soft,palette.line,palette.ink,palette.muted,SparkAccent.color(this,darkMode,palette.accent),palette.paper)
        window.statusBarColor = colors.bg
        window.navigationBarColor = colors.bg
        window.decorView.systemUiVisibility = if (darkMode) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    private fun ww() = LinearLayout.LayoutParams(-1, -2)
    private fun vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun space(parent: LinearLayout, n: Int) { parent.addView(View(this), LinearLayout.LayoutParams(1, dp(n))) }
    private fun bold() = Typeface.create(sans, Typeface.BOLD)
    private fun label(text: String, sp: Float = 16f, color: Int = colors.ink, face: Typeface = sans) =
        TextView(this).apply { this.text = text; textSize = sp; setTextColor(color); typeface = face; includeFontPadding = false; setLineSpacing(dp(3).toFloat(), 1.08f) }
    private fun card(fill: Int, radius: Int = 18, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun tap(fill: Int, radius: Int = 18) = RippleDrawable(
        ColorStateList.valueOf(if (darkMode) 0x28FFFFFF else 0x17000000),
        card(fill, radius), card(Color.WHITE, radius)
    )
    private fun button(text: String, filled: Boolean = false, action: () -> Unit) =
        label(text, 14f, if (filled) colors.paper else colors.ink, bold()).apply {
            minHeight = dp(48); setPadding(dp(13), dp(10), dp(13), dp(10)); gravity = Gravity.CENTER
            background = tap(if (filled) colors.ink else colors.soft, 24)
            isFocusable = true; setOnClickListener { action() }
        }
    private fun enable(view: View, enabled: Boolean) { view.isEnabled = enabled; view.alpha = if (enabled) 1f else .45f }
    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun main(action: () -> Unit) { ui.post { if (!destroyed) action() } }

    private fun buildScreen() {
        if (::prompt.isInitialized) promptDraft = prompt.text.toString()
        val root = vbox().apply { setBackgroundColor(colors.bg) }
        val header = row().apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val back = button("‹") { onBackPressed() }.apply {
            contentDescription = tr("Назад", "Back"); textSize = 25f; setPadding(0, 0, 0, 0)
        }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label("Arena", 22f, face = bold()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(View(this), LinearLayout.LayoutParams(dp(48), 1))
        root.addView(header, ww())
        val sc = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val body = vbox().apply { setPadding(dp(20), dp(12), dp(20), dp(32)) }
        sc.addView(body, ViewGroup.LayoutParams(-1, -2))
        root.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(label(tr("Сравнение моделей", "Model comparison"), 26f, face = serif), ww())
        space(body, 6)
        body.addView(label(tr("Один запрос, независимые ответы. Используются только модели из твоего API.", "One request, independent answers. Only models from your API are used."), 14f, colors.muted), ww())
        space(body, 22)
        body.addView(label(tr("Модели", "Models"), 16f, face = bold()), ww())
        space(body, 8)
        val modelBlock = vbox().apply { setPadding(dp(14), dp(14), dp(14), dp(14)); background = card(colors.surface, 18, colors.line) }
        modelSummary = label("", 15f)
        modelBlock.addView(modelSummary, ww())
        space(modelBlock, 8)
        catalogMessage = label(catalogStatus, 12f, colors.muted)
        modelBlock.addView(catalogMessage, ww())
        space(modelBlock, 12)
        val modelButtons = row()
        chooseButton = button(tr("Выбрать 2–3", "Choose 2–3")) { chooseModels() }
        refreshButton = button(tr("Обновить", "Refresh")) { loadCatalog() }
        modelButtons.addView(chooseButton, LinearLayout.LayoutParams(0, -2, 1f))
        modelButtons.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        modelButtons.addView(refreshButton, LinearLayout.LayoutParams(-2, -2))
        modelBlock.addView(modelButtons, ww())
        body.addView(modelBlock, ww())
        space(body, 20)
        body.addView(label(tr("Запрос", "Prompt"), 16f, face = bold()), ww())
        space(body, 8)
        prompt = EditText(this).apply {
            setText(promptDraft); hint = tr("Что спросить у моделей?", "What would you like to ask the models?"); setHintTextColor(colors.muted)
            setTextColor(colors.ink); textSize = 16f; typeface = sans
            gravity = Gravity.TOP or Gravity.START; setPadding(dp(15), dp(14), dp(15), dp(14))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4; maxLines = 8; filters = arrayOf(InputFilter.LengthFilter(ARENA_MAX_PROMPT_CHARS))
            background = card(colors.surface, 18, colors.line)
            isSaveEnabled = false
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { promptDraft = s?.toString().orEmpty(); if (::compareButton.isInitialized) controls() }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        body.addView(prompt, ww())
        space(body, 9)
        body.addView(label(tr("Без истории, памяти, файлов и системной инструкции. Параметры модели по умолчанию.", "No history, memory, files or system instructions. Default model parameters."), 12f, colors.muted), ww())
        space(body, 16)
        compareButton = button(tr("Сравнить", "Compare"), filled = true) { if (batch != null) cancelRound() else confirmRound() }
        body.addView(compareButton, ww())
        space(body, 10)
        body.addView(label(tr("Каждая модель — отдельный потенциально платный вызов. Цена зависит от твоего API. Повторных вызовов нет. Сравнение не сохраняется в чатах.", "Each model makes a separate potentially billable call. Pricing depends on your API. Calls are not retried. Comparisons are not saved to chat history."), 12f, colors.muted), ww())
        space(body, 23)
        status = label("", 14f, colors.muted, bold())
        body.addView(status, ww())
        resultBox = vbox()
        body.addView(resultBox, ww())
        cards.clear()
        if (results.isNotEmpty()) renderResults()
        setContentView(root)
        controls()
    }

    private fun loadCatalog() {
        if (catalogCall != null || batch != null) return
        val call = ApiCall()
        catalogCall = call
        catalogStatus = tr("Загружаю каталог моделей…", "Loading model catalog…")
        controls()
        catalogWorker.execute {
            try {
                val store = ChatStore(applicationContext)
                val settings = store.settings()
                main {
                    if (catalogCall !== call) return@main
                    val previousDark = darkMode
                    applyTheme(settings.theme)
                    if (previousDark != darkMode) buildScreen()
                    controls()
                }
                val key = store.apiKeyFor(settings.baseUrl)
                val cfg = if (key.isBlank()) null else ApiConfig(settings.baseUrl, key)
                val list = if (cfg == null) emptyList() else ApiClient.listModels(cfg, call).distinctBy { it.id }
                main {
                    if (catalogCall !== call) return@main
                    catalogCall = null
                    // A shared model ID does not imply a shared provider or permission.
                    if(catalogEndpoint!=settings.baseUrl||config!=null&&config!=cfg){selected.clear();loadedCatalog=false}
                    catalogEndpoint=settings.baseUrl
                    val ids = list.map { it.id }.toSet()
                    selected.retainAll(ids)
                    if (!loadedCatalog && settings.model in ids && selected.isEmpty()) selected.add(settings.model)
                    if (cfg != null && list.isNotEmpty()) loadedCatalog = true
                    config = cfg
                    catalog = list
                    catalogStatus = when {
                        cfg == null -> tr("Сначала подключи API-ключ в настройках Spark.", "Connect your API key in Spark settings first.")
                        list.isEmpty() -> tr("API не вернул модели. Обнови каталог.", "The API returned no models. Refresh the catalog.")
                        else -> tr("Доступно моделей: ", "Models available: ") + list.size
                    }
                    val previousDark = darkMode
                    applyTheme(settings.theme)
                    if (previousDark != darkMode) buildScreen()
                    controls()
                }
            } catch (e: Exception) {
                main {
                    if (catalogCall !== call) return@main
                    catalogCall = null
                    // Do not allow generation with an outdated catalog after failed refresh.
                    config = null; catalog = emptyList(); selected.clear()
                    catalogStatus = when {
                        e is ApiException && e.statusCode in listOf(401, 403) -> tr("API не принял ключ. Проверь подключение в настройках.", "The API rejected the key. Check your connection in Settings.")
                        e is ApiException -> e.message ?: tr("Не удалось загрузить каталог.", "Could not load catalog.")
                        else -> tr("Не удалось загрузить каталог. Проверь подключение.", "Could not load catalog. Check your connection.")
                    }
                    controls()
                }
            }
        }
    }

    private fun controls() {
        if (!::compareButton.isInitialized) return
        val running = batch != null
        val loading = catalogCall != null
        val modelNames = selected.mapNotNull { id -> catalog.firstOrNull { it.id == id }?.let { it.name.ifBlank { id } } }
        modelSummary.text = if (modelNames.isEmpty()) tr("Модели не выбраны", "No models selected") else modelNames.joinToString(" ·  ", tr("Выбрано: ", "Selected: ") + modelNames.size + "\n")
        catalogMessage.text = catalogStatus
        enable(chooseButton, !running && !loading && config != null && catalog.isNotEmpty())
        enable(refreshButton, !running && !loading)
        enable(prompt, !running)
        compareButton.text = if (running) tr("Остановить сравнение", "Stop comparison") else if (selected.size in 2..3) tr("Сравнить ", "Compare ") + selected.size + tr(" модели", " models") else tr("Сравнить", "Compare")
        enable(compareButton, running || (!loading && config != null && selected.size in 2..3 && promptDraft.isNotBlank()))
    }

    private fun chooseModels() {
        if (batch != null || catalogCall != null || catalog.isEmpty()) return
        val pending = LinkedHashSet(selected)
        val dialog = Dialog(this)
        chooser = dialog
        val panel = vbox().apply { background = card(colors.bg, 24); setPadding(dp(17), dp(16), dp(17), dp(16)) }
        panel.addView(label(tr("Выбрать модели", "Choose models"), 20f, face = bold()), ww())
        space(panel, 6)
        val count = label(tr("Выбери от двух до трёх", "Choose two to three"), 13f, colors.muted)
        panel.addView(count, ww())
        space(panel, 12)
        val search = EditText(this).apply {
            hint = tr("Поиск по названию или ID", "Search by name or ID"); setHintTextColor(colors.muted); setTextColor(colors.ink)
            textSize = 14f; typeface = sans; isSingleLine = true; setPadding(dp(12), dp(11), dp(12), dp(11))
            background = card(colors.surface, 15, colors.line)
        }
        panel.addView(search, ww())
        space(panel, 8)
        val sc = ScrollView(this)
        val list = vbox()
        sc.addView(list, ViewGroup.LayoutParams(-1, -2))
        // The list takes the remaining height; header and actions stay visible
        // when the window is resized by rotation or the keyboard.
        panel.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        space(panel, 8)
        val done = button(tr("Готово", "Done"), true) { selected.clear(); selected.addAll(pending); dialog.dismiss(); controls() }
        val cancel = button(tr("Отмена", "Cancel")) { dialog.dismiss() }
        val actions = row(); actions.addView(cancel, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        actions.addView(done, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(actions, ww())
        fun fill() {
            val query = search.text.toString().trim()
            val filtered = catalog.filter { it.name.contains(query, true) || it.id.contains(query, true) }
            count.text = tr("Выбрано: ", "Selected: ") + pending.size + " / 3"
            list.removeAllViews()
            if (filtered.isEmpty()) list.addView(label(tr("Модели не найдены", "No models found"), 14f, colors.muted), ww())
            filtered.take(100).forEach { model ->
                val checked = model.id in pending
                val item = row().apply {
                    background = tap(if (checked) colors.soft else Color.TRANSPARENT, 12)
                    minimumHeight = dp(56); setPadding(dp(9), dp(7), dp(9), dp(7)); isFocusable = true
                    isSelected = checked
                }
                val titles = vbox()
                titles.addView(label(model.name.ifBlank { model.id }, 14f, face = bold()), ww())
                if (model.name.isNotBlank() && model.name != model.id) titles.addView(label(model.id, 11f, colors.muted), ww())
                item.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
                item.addView(label(if (checked) "✓" else "○", 20f, if (checked) colors.accent else colors.muted).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(37), dp(37)))
                item.contentDescription = model.name.ifBlank { model.id } + if (checked) tr(", выбрано", ", selected") else tr(", не выбрано", ", not selected")
                item.setOnClickListener {
                    if (model.id in pending) pending.remove(model.id)
                    else if (pending.size < 3) pending.add(model.id)
                    else { say(tr("Можно выбрать не более трёх моделей", "You can select up to three models")); return@setOnClickListener }
                    val y = sc.scrollY
                    fill()
                    sc.post { sc.scrollTo(0, y) }
                }
                list.addView(item, ww())
            }
            if (filtered.size > 100) list.addView(label(tr("Уточни поиск для просмотра остальных моделей.", "Refine your search to see other models."), 12f, colors.muted), ww())
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { fill() }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        dialog.setContentView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog.setOnDismissListener { if (chooser === dialog) chooser = null }
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        fill()
        dialog.show()
        sizeChooser(dialog)
    }

    private fun confirmRound() {
        if (GenerationCoordinator.activeCount() > 0) { say(tr("Сначала дождись ответов в чатах.", "Wait for active chat responses first.")); return }
        if (WorkCoordinator.isActive()) { say(tr("Сначала дождись завершения Work.", "Wait for Work to finish first.")); return }
        if (hasActiveComparison()) { say(tr("Сравнение моделей уже выполняется.", "A model comparison is already running.")); return }
        val cfg = config ?: return
        val ids = selected.toList().filter { id -> catalog.any { it.id == id } }
        val text = prompt.text.toString()
        if (batch != null || catalogCall != null || ids.size !in 2..3 || text.isBlank() || text.length > ARENA_MAX_PROMPT_CHARS) return
        android.app.AlertDialog.Builder(this, if (darkMode) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(tr("Сравнить ${ids.size} модели?", "Compare ${ids.size} models?"))
            .setMessage(tr("Провайдер: ${ModelProvider.display(cfg.baseUrl)}. Один и тот же запрос будет отправлен в ${ids.size} отдельных потенциально платных вызовах. История чата и файлы не отправляются. Продолжить?", "Provider: ${ModelProvider.display(cfg.baseUrl)}. The same prompt will be sent in ${ids.size} separate potentially billable calls. Chat history and files will not be sent. Continue?"))
            .setNegativeButton(tr("Отмена", "Cancel"), null)
            .setPositiveButton(tr("Сравнить", "Compare")) { _, _ ->
                if (batch == null && config === cfg && selected.toList() == ids) verifyCatalogAndStart(cfg, ids, text)
            }.show()
    }

    private fun verifyCatalogAndStart(cfg:ApiConfig,ids:List<String>,text:String){
        if(catalogCall!=null||batch!=null)return
        val guard=ApiCall();catalogCall=guard;controls()
        catalogWorker.execute{
            val current=runCatching{
                val store=ChatStore(applicationContext);val settings=store.settings()
                settings.baseUrl==cfg.baseUrl&&store.apiKeyFor(settings.baseUrl)==cfg.apiKey
            }.getOrDefault(false)
            main {
                if(catalogCall!==guard)return@main
                catalogCall=null
                if(!current||config!==cfg){
                    config=null;catalog=emptyList();selected.clear();loadedCatalog=false
                    say(tr("Провайдер или ключ изменился. Обновляю каталог.","Provider or key changed. Refreshing the catalog."));loadCatalog()
                }else if(batch==null&&selected.toList()==ids&&prompt.text.toString()==text)startRound(cfg,ids,text)
                else controls()
            }
        }
    }

    private fun startRound(cfg: ApiConfig, ids: List<String>, text: String) {
        if (batch != null) return
        // Both actual compare and chat starts are on the UI thread. Check at
        // confirmed launch (not just when the screen/dialog was opened).
        if (GenerationCoordinator.activeCount() > 0) { say(tr("Сначала дождись ответов в чатах.", "Wait for active chat responses first.")); return }
        if (WorkCoordinator.isActive()) { say(tr("Сначала дождись завершения Work.", "Wait for Work to finish first.")); return }
        val lease = ArenaComparisonLease.tryAcquire() ?: run {
            say(tr("Сравнение моделей уже выполняется.", "A model comparison is already running.")); return
        }
        val remaining = AtomicInteger(ids.size)
        val run: ArenaBatch
        try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(prompt.windowToken, 0)
            prompt.clearFocus()
            val thisRound = ++round
            results.clear()
            ids.forEach { results[it] = ArenaResult(it) }
            run = ArenaBatch(cfg, ids, text, { result ->
                // Keep lease until the API workers really finish, even if this Activity
                // has been closed or is no longer accepting UI callbacks.
                if (result.state != ArenaState.RUNNING && remaining.decrementAndGet() == 0) {
                    ArenaComparisonLease.release(lease)
                }
                main {
                    if (round != thisRound || result.modelId !in results) return@main
                    results[result.modelId] = result
                    updateCard(result)
                    if (results.values.all { it.state != ArenaState.RUNNING }) {
                        batch = null; controls()
                    }
                    updateStatus()
                }
            })
            batch = run
            renderResults()
            controls()
        } catch (_: Exception) {
            // Construction/UI preparation failed before any worker was submitted.
            batch?.cancel(); batch = null
            ArenaComparisonLease.release(lease)
            results.clear()
            renderResults(); controls()
            say(tr("Не удалось запустить сравнение.", "Could not start comparison."))
            return
        }
        // ArenaBatch guarantees a terminal event even for a failed worker submission.
        // Never release the lease from an Activity lifecycle callback.
        run.start()
    }

    private fun cancelRound() {
        batch?.cancel()
        compareButton.text = tr("Останавливаю…", "Stopping…")
        enable(compareButton, false)
    }

    private fun renderResults() {
        resultBox.removeAllViews()
        cards.clear()
        results.forEach { (id, result) ->
            space(resultBox, 10)
            val group = vbox().apply { background = card(colors.surface, 18, colors.line); setPadding(dp(15), dp(14), dp(15), dp(14)) }
            val model = catalog.firstOrNull { it.id == id }
            group.addView(label(model?.name?.ifBlank { id } ?: id, 17f, face = bold()), ww())
            if (model?.name?.isNotBlank() == true && model.name != id) group.addView(label(id, 12f, colors.muted), ww())
            space(group, 8)
            val state = label("", 13f, colors.accent, bold())
            group.addView(state, ww())
            space(group, 5)
            val usage = label("", 12f, colors.muted)
            group.addView(usage, ww())
            space(group, 12)
            val response = label("", 16f, face = serif).apply { setTextIsSelectable(true) }
            group.addView(response, ww())
            space(group, 9)
            val copy = button(tr("Копировать ответ", "Copy response")) {
                val current = results[id]?.text.orEmpty()
                if (current.isNotBlank()) {
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(tr("Ответ Arena", "Arena response"), current))
                    say(tr("Ответ скопирован", "Response copied"))
                }
            }
            group.addView(copy, ww())
            resultBox.addView(group, ww())
            cards[id] = ResultCard(state, usage, response, copy)
            updateCard(result)
        }
        updateStatus()
    }

    private fun updateCard(result: ArenaResult) {
        val c = cards[result.modelId] ?: return
        val seconds = String.format(Locale("ru"), tr("%.1f с", "%.1f s"), result.elapsedMs / 1000.0)
        val stage = when (result.state) {
            ArenaState.RUNNING -> tr("В процессе", "In progress")
            ArenaState.COMPLETE -> tr("Готово", "Done")
            ArenaState.CANCELLED -> tr("Остановлено", "Stopped")
            ArenaState.ERROR -> tr("Ошибка", "Error")
        }
        c.status.text = stage + (if (result.state == ArenaState.RUNNING && result.elapsedMs == 0L) "" else " · " + seconds) + (result.error?.let { "\n" + it } ?: "")
        c.status.setTextColor(if (result.state == ArenaState.ERROR) colors.ink else colors.accent)
        // Never estimate or claim billing/token counts when the provider did not return usage.
        val u = result.usage
        fun n(value: Int?) = value?.toString() ?: "—"
        c.usage.text = tr("Вход: ${n(u?.inputTokens)} · Выход: ${n(u?.outputTokens)} · Кэш: ${n(u?.cachedTokens)}", "Input: ${n(u?.inputTokens)} · Output: ${n(u?.outputTokens)} · Cache: ${n(u?.cachedTokens)}") +
            if (u == null) tr(" · API не сообщил usage", " · API did not report usage") else ""
        c.response.text = result.text.ifBlank {
            when (result.state) {
                ArenaState.RUNNING -> tr("Ожидаю ответ…", "Waiting for response…")
                ArenaState.CANCELLED -> tr("Ответ не получен.", "No response received.")
                else -> tr("Нет текста ответа.", "No response text.")
            }
        }
        enable(c.copy, result.text.isNotBlank())
    }

    private fun updateStatus() {
        val finished = results.values.count { it.state != ArenaState.RUNNING }
        status.text = if (results.isEmpty()) "" else when {
            batch != null -> tr("Завершено: $finished из ${results.size}", "Finished: $finished of ${results.size}")
            else -> tr("Сравнение завершено · $finished из ${results.size}", "Comparison complete · $finished of ${results.size}")
        }
    }

    override fun onBackPressed() {
        if (batch == null) { super.onBackPressed(); return }
        android.app.AlertDialog.Builder(this, if (darkMode) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(tr("Остановить сравнение?", "Stop comparison?"))
            .setMessage(tr("Незавершённые запросы будут отменены. Провайдер может тарифицировать уже выполненную работу.", "Unfinished requests will be cancelled. The provider may charge for work already completed."))
            .setNegativeButton(tr("Остаться", "Stay"), null)
            .setPositiveButton(tr("Остановить и выйти", "Stop and exit")) { _, _ -> batch?.cancel(); finish() }
            .show()
    }

    override fun onDestroy() {
        destroyed = true
        round++
        chooser?.dismiss(); chooser = null
        catalogCall?.cancel(); catalogCall = null
        batch?.cancel(); batch = null
        config = null
        catalogWorker.shutdownNow()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
