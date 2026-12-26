package dev.lumen.chat

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import android.widget.FrameLayout
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayInputStream

/**
 * Lazily mounts a maximum of three isolated widget WebViews into the actual message list.
 * Existing views survive a normal chat rebuild (including starting/finishing another answer)
 * and scrolling until evicted. Off-screen widgets are paused, never all loaded at once.
 * Nothing is written to persistent storage from JS; revisiting a different chat starts fresh.
 */
internal object InlineWidgetPresentation {
    const val REVEAL_MS=180L
    const val PROBE_TIMEOUT_MS=5_000L
    fun measuredHeight(raw:Double?,maxDp:Int):Int? =
        raw?.takeIf{it.isFinite()&&it>0}?.let{kotlin.math.ceil(it.coerceAtMost(16384.0)).toInt().plus(2).coerceIn(72,maxDp)}
    fun probeDelay(unchanged:Int):Long=when{
        unchanged>=8->1500L
        unchanged>=3->1000L
        else->600L
    }
    fun shouldReveal(ready:Boolean,attached:Boolean,paused:Boolean,motion:Boolean)=!ready&&attached&&!paused&&motion
}

internal class InlineWidgets(private val context: Context, private val sparkDefaults:Boolean=true) {
    companion object {
        const val MAX_LIVE = 3; private const val FALLBACK_MIN_DP = 96
        internal fun initialHeight(screenHeightDp:Int)= (screenHeightDp*.34f).toInt().coerceIn(180,260)
    }
    private data class Slot(val key: String, val html: String, val dark: Boolean, val host: FrameLayout)
    private data class Version(val html:String,val dark:Boolean)
    private data class Live(val html: String, val dark: Boolean, val view: WebView, var paused: Boolean = false,
                            var probeQueued: Boolean = false,var missedHeights:Int=0,
                            var ready:Boolean=false,var stableProbes:Int=0,var probeTicket:Long=0)
    private val slots = LinkedHashMap<String, Slot>()
    private val live = LinkedHashMap<String, Live>(8, .75f, true)
    private val failed = HashSet<String>()
    // Keep source identity even after a failure or LRU eviction. Otherwise an
    // edited/retried answer with the same message key inherits a stale failure
    // or height although it is a completely different document.
    private val versions=HashMap<String,Version>()
    private val measuredHeights = HashMap<String, Int>()
    private var chatId: String? = null
    private var paused = false
    private var activeViewport: View? = null
    private var queued = false

    /** New render pass; use same message IDs to retain interactive slider/state. */
    fun begin(id: String?) {
        if (chatId != id) {
            clear()
            chatId = id
        }
        slots.clear()
    }

    private fun maxHeightDp(): Int {
        val window=context.resources.configuration.screenHeightDp.coerceAtLeast(320)
        return (window*.72f).toInt().coerceIn(220,540)
    }

    /** Keep a compact temporary layout; the visible document still supplies
     * actual intrinsic height up to the existing tall-widget scroll budget. */
    fun heightDp(key:String):Int = measuredHeights[key]?.coerceAtMost(maxHeightDp())
        ?: minOf(maxHeightDp(),initialHeight(context.resources.configuration.screenHeightDp))

    private fun tr(ru:String,en:String)=SparkLocale.t(context,ru,en)

    private fun px(dp:Int)=(dp*context.resources.displayMetrics.density+.5f).toInt()

    private fun setHeight(slot:Slot, dp:Int, preserve:Boolean=true) {
        val host=slot.host
        val next=px(dp.coerceIn(72,maxHeightDp()))
        val params=host.layoutParams ?: return
        val old=params.height.takeIf{it>0}?:host.height
        if(params.height>0&&kotlin.math.abs(old-next)<=px(2))return
        val scroll=activeViewport as? ScrollView
        val oldY=scroll?.scrollY ?: 0
        val stick=preserve&&scroll!=null&&
            ((scroll.getChildAt(0)?.height ?: 0)-scroll.height-oldY)<px(56)
        val above=preserve&&scroll!=null&&host.isAttachedToWindow&&run {
            val a=IntArray(2);val b=IntArray(2)
            host.getLocationInWindow(a);scroll.getLocationInWindow(b)
            a[1]+host.height<=b[1]
        }
        if(scroll!=null&&(stick||above)){
            host.addOnLayoutChangeListener(object:View.OnLayoutChangeListener{
                override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,orr:Int,ob:Int){
                    v.removeOnLayoutChangeListener(this)
                    scroll.post{
                        if(activeViewport!==scroll||!scroll.isAttachedToWindow)return@post
                        // Do not yank the chat down if the user started reading
                        // earlier messages before this asynchronous layout callback.
                        if(stick&&kotlin.math.abs(scroll.scrollY-oldY)<=px(3))
                            scroll.scrollTo(0,((scroll.getChildAt(0)?.height ?: 0)-scroll.height).coerceAtLeast(0))
                        else if(above&&scroll.scrollY==oldY)scroll.scrollTo(0,(oldY+next-old).coerceAtLeast(0))
                    }
                }
            })
        }
        host.layoutParams=params.apply{height=next}
    }

    /** Read the sole number in the trusted outer document. No Javascript bridge or
     * command, file, chat or key access; the iframe's untrusted hint is clamped twice. */
    private fun scheduleProbe(key:String, view:WebView, delay:Long=160L) {
        val session=live[key]?.takeIf{it.view===view} ?:return
        if(session.probeQueued||session.paused||paused)return
        session.probeQueued=true
        val ticket=++session.probeTicket
        view.postDelayed({
            val current=live[key]?.takeIf{it.view===view&&it.probeTicket==ticket} ?:return@postDelayed
            if(current.paused||paused||!view.isAttachedToWindow){
                current.probeQueued=false;return@postDelayed
            }
            // Renderer callbacks can disappear after a process hang. A bounded,
            // token-scoped watchdog must not survive eviction or off-screen pause.
            val watchdog=Runnable{
                val waiting=live[key]?.takeIf{it.view===view&&it.probeTicket==ticket}
                if(waiting!=null&&waiting.probeQueued&&!waiting.paused&&!paused&&view.isAttachedToWindow)fail(key)
            }
            view.postDelayed(watchdog,InlineWidgetPresentation.PROBE_TIMEOUT_MS)
            try{
                view.evaluateJavascript("window.__lumenWidgetHeight||0"){ result ->
                    view.removeCallbacks(watchdog)
                    val refreshed=live[key]?.takeIf{it.view===view&&it.probeTicket==ticket} ?:return@evaluateJavascript
                    refreshed.probeQueued=false
                    if(refreshed.paused||paused||!view.isAttachedToWindow)return@evaluateJavascript
                    val size=InlineWidgetPresentation.measuredHeight(result?.toDoubleOrNull(),maxHeightDp())
                    if(size!=null){
                        refreshed.missedHeights=0
                        if(measuredHeights[key]!=size){
                            refreshed.stableProbes=0
                            measuredHeights[key]=size
                            slots[key]?.let{setHeight(it,size)}
                        }else refreshed.stableProbes=(refreshed.stableProbes+1).coerceAtMost(8)
                        reveal(refreshed)
                    }else if(!refreshed.ready&&++refreshed.missedHeights>=12){
                        // No positive layout signal; do not silently leave a blank region.
                        fail(key);return@evaluateJavascript
                    }
                    scheduleProbe(key,view,InlineWidgetPresentation.probeDelay(refreshed.stableProbes))
                }
            }catch(_:RuntimeException){view.removeCallbacks(watchdog);fail(key)}
        },delay)
    }

    private fun reveal(session:Live){
        if(session.ready)return
        val view=session.view
        val animate=InlineWidgetPresentation.shouldReveal(session.ready,view.isAttachedToWindow,
            paused||session.paused,ValueAnimator.areAnimatorsEnabled())
        session.ready=true
        (view.parent as? FrameLayout)?.let{host->
            for(i in host.childCount-1 downTo 0)if(host.getChildAt(i)!==view)host.removeViewAt(i)
        }
        view.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        view.animate().cancel()
        if(animate)view.animate().alpha(1f).setDuration(InlineWidgetPresentation.REVEAL_MS).start()
        else view.alpha=1f
    }

    private fun pauseLive(session:Live){
        session.view.animate().cancel()
        if(session.ready)session.view.alpha=1f
        session.probeQueued=false;session.probeTicket++
        session.view.onPause()
        session.paused=true
    }

    fun add(key: String, html: String, dark: Boolean, host: FrameLayout) {
        if (!InlineWidgetMarkup.supported(html)) {
            showText(host,dark,tr("Этот HTML слишком большой или пустой. Исходник доступен в действиях ответа.","This HTML is too large or empty. Source is available in reply actions."))
            return
        }
        val slot = Slot(key, html, dark, host)
        slots[key] = slot
        val version=Version(html,dark)
        val previous=versions.put(key,version)
        if(previous!=null&&previous!=version){
            release(key,false);failed.remove(key);measuredHeights.remove(key)
            setHeight(slot,heightDp(key),preserve=false)
        }
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update(activeViewport) }
        val current = live[key]
        if (current != null) {
            if (current.html == html && current.dark == dark) {
                mount(slot, current.view)
                return
            }
            release(key, false)
            failed.remove(key)
            measuredHeights.remove(key)
        }
        placeholder(slot)
    }

    private fun showText(host: FrameLayout, dark: Boolean, value: String) {
        host.removeAllViews()
        host.addView(TextView(context).apply {
            text = value
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(if (dark) "#A7A7A5" else "#626260"))
            setPadding(px(12), px(12), px(12), px(12))
        }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        wrapFallback(host,84)
    }

    /** A native error can wrap at large system font sizes; never clip its action. */
    private fun wrapFallback(host:FrameLayout,minDp:Int){
        host.minimumHeight=px(minDp)
        host.layoutParams=host.layoutParams.apply{height=ViewGroup.LayoutParams.WRAP_CONTENT}
    }

    private fun placeholder(slot: Slot) {
        if(slot.key in failed){
            // Retry in place rather than asking the user to reopen the entire
            // chat. Re-run only the same isolated local document after an actual tap.
            slot.host.removeAllViews()
            val label=Color.parseColor(if(slot.dark)"#B7B7B5" else "#626260")
            val ink=Color.parseColor(if(slot.dark)"#F1F1EF" else "#191919")
            val surface=Color.parseColor(if(slot.dark)"#272727" else "#F0F0EE")
            val outline=Color.parseColor(if(slot.dark)"#414141" else "#DCDCD8")
            val column=LinearLayout(context).apply{
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                setPadding(px(12),px(6),px(12),px(6))
            }
            column.addView(TextView(context).apply{
                text=tr("Не удалось показать интерактив. Исходник сохранён.","Could not show the interactive. Source is preserved.")
                textSize=14f;gravity=Gravity.CENTER;setTextColor(label)
            },LinearLayout.LayoutParams(-1,-2))
            column.addView(Button(context).apply{
                text=tr("Повторить","Retry");isAllCaps=false;textSize=14f;setTextColor(ink)
                minHeight=px(48);minimumHeight=px(48);minWidth=px(104)
                setPadding(px(14),0,px(14),0)
                background=android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22444444),
                    android.graphics.drawable.GradientDrawable().apply{
                        setColor(surface);cornerRadius=px(12).toFloat();setStroke(px(1).coerceAtLeast(1),outline)
                    },null)
                contentDescription=tr("Повторить загрузку интерактива","Retry loading interactive")
                setOnClickListener{
                    if(paused||slots[slot.key]!==slot||!slot.host.isAttachedToWindow)return@setOnClickListener
                    failed.remove(slot.key);measuredHeights.remove(slot.key)
                    placeholder(slot);setHeight(slot,heightDp(slot.key),preserve=false)
                    update(activeViewport)
                }
            },LinearLayout.LayoutParams(-2,-2).apply{topMargin=px(7)})
            slot.host.addView(column,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
            wrapFallback(slot.host,FALLBACK_MIN_DP)
        }else{
            // Transparent transient indicator only; never a persistent label/card.
            slot.host.minimumHeight=0
            slot.host.removeAllViews()
            slot.host.addView(loadingLayer(slot.dark),FrameLayout.LayoutParams(-1,-1))
        }
    }

    private fun loadingLayer(dark:Boolean):View=FrameLayout(context).apply{
        // Blocks premature pointer events; removed completely after first measured layout.
        isClickable=true
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(ProgressBar(context).apply{
            contentDescription=tr("Загрузка интерактива","Loading interactive")
            indeterminateTintList=android.content.res.ColorStateList.valueOf(
                Color.parseColor(if(dark)"#A7A7A5" else "#626260"))
        },FrameLayout.LayoutParams(px(24),px(24),Gravity.CENTER))
    }

    private fun mount(slot: Slot, view: WebView) {
        if (view.parent === slot.host) return
        val current=live[slot.key]?.takeIf{it.view===view}?:return
        // Explicit reparenting without reloading the document (preserves current control values).
        (view.parent as? ViewGroup)?.removeView(view)
        slot.host.removeAllViews()
        view.animate().cancel()
        view.alpha=if(current.ready)1f else 0f
        view.importantForAccessibility=if(current.ready)View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        slot.host.addView(view, FrameLayout.LayoutParams(-1, -1))
        if(!current.ready)slot.host.addView(loadingLayer(slot.dark),FrameLayout.LayoutParams(-1,-1))
    }

    fun end(viewport: View?) {
        live.keys.filter { it !in slots }.toList().forEach { release(it, false) }
        failed.retainAll(slots.keys)
        versions.keys.retainAll(slots.keys)
        measuredHeights.keys.retainAll(slots.keys)
        update(viewport)
    }

    fun update(viewport: View?) {
        if (viewport == null) return
        activeViewport = viewport
        if (queued || paused) return
        queued = true
        viewport.post {
            queued = false
            val v = activeViewport ?: return@post
            if (v.isAttachedToWindow && !paused) refresh(v)
        }
    }

    private fun refresh(viewport: View) {
        val screen = Rect()
        if (!viewport.getGlobalVisibleRect(screen)) {
            live.values.filterNot{it.paused}.forEach(::pauseLive)
            return
        }
        val visible = ArrayList<Pair<Slot, Int>>()
        for (slot in slots.values) {
            if (slot.key in failed || !slot.host.isAttachedToWindow) continue
            val bounds = Rect()
            if (slot.host.getGlobalVisibleRect(bounds) && bounds.intersect(screen) && bounds.height() > 0) {
                visible += slot to bounds.height()
            }
        }
        val chosen = visible.sortedByDescending { it.second }.take(MAX_LIVE).map { it.first }
        val selected = chosen.map { it.key }.toSet()
        live.entries.toList().forEach { (key, value) ->
            if (key !in selected && !value.paused) {
                pauseLive(value)
            }
        }
        chosen.forEach { slot ->
            val current = live[slot.key]
            if (current != null) {
                mount(slot, current.view)
                if (current.paused) {
                    current.view.onResume()
                    current.paused = false
                }
                scheduleProbe(slot.key,current.view)
            } else if (slot.key !in failed) {
                if (live.size == MAX_LIVE) {
                    // LRU off-screen session only; never evict a visible selected one.
                    val evict = live.keys.firstOrNull { it !in selected }
                    if (evict != null) release(evict, true) else return@forEach
                }
                load(slot)
            }
        }
    }

    fun pause() {
        paused = true
        live.values.forEach {
            if (!it.paused) pauseLive(it)
        }
    }

    fun resume(viewport: View?) {
        paused = false
        update(viewport)
    }

    fun clear() {
        live.keys.toList().forEach { release(it, false) }
        slots.clear()
        failed.clear()
        versions.clear()
        measuredHeights.clear()
        chatId = null
        activeViewport = null
        queued = false
    }

    private fun release(key: String, replace: Boolean) {
        val view = live.remove(key)?.view ?: return
        view.animate().cancel()
        (view.parent as? ViewGroup)?.removeView(view)
        runCatching { view.stopLoading() };runCatching { view.destroy() }
        if (replace) slots[key]?.let(::placeholder)
    }

    private fun fail(key: String) {
        failed.add(key)
        release(key, false)
        slots[key]?.let(::placeholder)
    }

    private fun blocked(): WebResourceResponse = WebResourceResponse(
        "text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0))
    )

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun load(slot: Slot) {
        val safe = try {
            TouchWidget(context)
        } catch (_: RuntimeException) {
            failed.add(slot.key);placeholder(slot);return
        }
        val key = slot.key
        live[key] = Live(slot.html, slot.dark, safe)
        try {
            safe.onInteractionEnd={
                live[key]?.takeIf{it.view===safe&&!it.paused&&!paused}?.let{session->
                    session.stableProbes=0
                    // Supersede a scheduled slow idle probe; its ticket becomes stale.
                    session.probeTicket++;session.probeQueued=false
                    scheduleProbe(key,safe,100L)
                }
            }
            safe.setBackgroundColor(Color.TRANSPARENT)
            safe.overScrollMode = View.OVER_SCROLL_NEVER
            safe.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            safe.isHorizontalScrollBarEnabled = false
            safe.settings.apply {
                javaScriptEnabled = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                allowFileAccess = false
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                blockNetworkLoads = true
                blockNetworkImage = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                domStorageEnabled = false
                databaseEnabled = false
                saveFormData = false
                setGeolocationEnabled(false)
                mediaPlaybackRequiresUserGesture = true
                setSupportZoom(false)
                textZoom = 100
            }
            safe.setDownloadListener { _, _, _, _, _ -> /* sandbox blocks all downloads */ }
            safe.webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
                override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                    callback.invoke(origin, false, false)
                }
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean,
                                            resultMsg: android.os.Message?): Boolean = false
                override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<android.net.Uri>>?,
                                               params: FileChooserParams?): Boolean {
                    callback?.onReceiveValue(null);return true
                }
                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                    result.cancel();return true
                }
                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                    result.cancel();return true
                }
                override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?,
                                        result: JsPromptResult): Boolean {
                    result.cancel();return true
                }
                override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                    result.confirm();return true
                }
            }
            safe.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !(request.url.toString() == "about:srcdoc" && !request.isForMainFrame)
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = url != "about:srcdoc"
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val url = request.url
                    if (url.toString() == "about:blank" || (!request.isForMainFrame && url.toString() == "about:srcdoc")) return null
                    // Only local binary image/font data; executable data: documents are never allowed.
                    val data = url.encodedSchemeSpecificPart.orEmpty().take(80).lowercase(java.util.Locale.ROOT)
                    // The initial data: main document is the static host shell created in Kotlin;
                    // sandboxed model code cannot navigate the top frame.
                    if (request.isForMainFrame && url.scheme == "data" && data.startsWith("text/html")) return null
                    if (!request.isForMainFrame && url.scheme == "data" &&
                        (data.startsWith("image/png;") || data.startsWith("image/jpeg;") ||
                         data.startsWith("image/webp;") || data.startsWith("image/gif;") ||
                         data.startsWith("image/svg+xml;") || data.startsWith("font/"))) return null
                    return blocked()
                }
                override fun onPageFinished(view:WebView,url:String) { scheduleProbe(key,view) }
                override fun onReceivedError(view:WebView,request:WebResourceRequest,error:android.webkit.WebResourceError){
                    if(request.isForMainFrame&&live[key]?.view===view)fail(key)
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (live[key]?.view === view) fail(key)
                    return true
                }
            }
            if (Build.VERSION.SDK_INT >= 29) safe.webViewRenderProcessClient = object : WebViewRenderProcessClient() {
                override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
                    // A generated infinite loop must not leave the chat hanging indefinitely.
                    renderer?.terminate()
                }
                override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) {}
            }
            mount(slot, safe)
            safe.loadDataWithBaseURL(null, InlineWidgetMarkup.page(slot.html, slot.dark, sparkDefaults), "text/html", "UTF-8", null)
            scheduleProbe(key,safe)
        } catch (_: RuntimeException) {
            fail(key)
        }
    }

    /** Protect a range slider/canvas drag from the surrounding ScrollView's gesture interception.
     * Vertical drag stays inside the widget (these documents can scroll independently).
     * Touching the surrounding native chat, including the header/footer, still scrolls normally.
     */
    private class TouchWidget(context: Context) : WebView(context) {
        var onInteractionEnd:(()->Unit)?=null
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    parent?.requestDisallowInterceptTouchEvent(false)
            }
            val handled=super.onTouchEvent(event)
            if(event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL)onInteractionEnd?.invoke()
            return handled
        }
    }
}
