package dev.lumen.chat

import kotlin.math.abs

/**
 * Presentation-only navigation for Spark 2.0. IDs are namespaced by mode, and
 * the reducer never performs requests, writes messages, or interrupts jobs.
 * Persist drafts through the existing ChatStore / Work draft storage, not this
 * cache. A null ID is a new composer (not a synthetic saved conversation).
 */
internal object SparkNavigation {
    enum class Mode { CHAT, WORK }
    enum class Drawer { HISTORY, FILES }
    data class Route(val mode: Mode, val id: String? = null)
    data class HistoryItem(
        val route: Route,
        val title: String,
        val updatedAt: Long,
        val pinned: Boolean = false
    )
    /** For stable dynamic layouts prefer message/file ID + offset, fall back
     * to absolute Y if the semantic child is no longer visible. */
    data class ScrollAnchor(
        val itemId: String? = null,
        val offsetPx: Int = 0,
        val absoluteY: Int = 0,
        val followingEnd: Boolean = false
    ) {
        fun clampedY(maxY: Int): Int = absoluteY.coerceIn(0, maxY.coerceAtLeast(0))
    }
    data class Draft(val text: String = "", val selectionStart: Int = text.length,
                     val selectionEnd: Int = selectionStart) {
        fun normalized(): Draft {
            val a=selectionStart.coerceIn(0,text.length)
            val b=selectionEnd.coerceIn(0,text.length)
            return copy(selectionStart=minOf(a,b),selectionEnd=maxOf(a,b))
        }
    }
    data class ViewState(val scroll: ScrollAnchor = ScrollAnchor(), val draft: Draft = Draft())
    data class State(
        val route: Route = Route(Mode.CHAT),
        val last: Map<Mode, Route> = emptyMap(),
        val views: Map<Route, ViewState> = emptyMap(),
        val drawer: Drawer? = null,
        val agent: Boolean = false
    )
    sealed class Event {
        data class SwitchMode(val mode: Mode): Event()
        data class Open(val route:Route): Event()
        data class Snapshot(val route:Route,val view: ViewState): Event()
        data class ShowDrawer(val drawer: Drawer): Event()
        data class Forget(val route: Route): Event()
        object CloseDrawer: Event()
        object Agent: Event()
        object Chats: Event()
        object Back: Event()
    }
    fun reduce(state: State,event: Event): State = when(event) {
        is Event.SwitchMode -> open(state, state.last[event.mode] ?: Route(event.mode))
        is Event.Open -> open(state,event.route)
        is Event.Snapshot -> state.copy(views=state.views + (event.route to event.view.copy(draft=event.view.draft.normalized())))
        is Event.ShowDrawer -> state.copy(drawer=event.drawer)
        Event.CloseDrawer -> state.copy(drawer=null)
        Event.Agent -> state.copy(agent=true,drawer=null)
        Event.Chats -> state.copy(agent=false,drawer=null)
        Event.Back -> when {
            state.drawer!=null -> state.copy(drawer=null)
            state.agent -> state.copy(agent=false)
            state.route.mode==Mode.WORK -> open(state,state.last[Mode.CHAT] ?: Route(Mode.CHAT))
            else -> state
        }
        is Event.Forget -> {
            val forgotten=event.route
            val last=state.last.filterValues{it!=forgotten}
            val route=if(state.route==forgotten) Route(forgotten.mode) else state.route
            state.copy(last=last,views=state.views-forgotten,route=route,drawer=null)
        }
    }
    private fun open(state:State,route:Route):State = state.copy(
        route=route,last=state.last+(state.route.mode to state.route)+(route.mode to route),drawer=null,agent=false)
    /** A single timeline sorted from real storage inputs; mode remains on every
     * row. Callers must pre-filter temporary/private Agent and project scopes. */
    fun history(chat: List<HistoryItem>,work: List<HistoryItem>):List<HistoryItem> =
        (chat.filter{it.route.mode==Mode.CHAT}+work.filter{it.route.mode==Mode.WORK})
            .filter{it.route.id!=null}.groupBy{it.route}.values.map{items->items.maxByOrNull{it.updatedAt}!!}
            .sortedWith(compareByDescending<HistoryItem>{it.pinned}.thenByDescending{it.updatedAt}.thenBy{it.route.mode.name}.thenBy{it.route.id})
    /** Pure swipe intent: no consumption until decisive horizontal movement.
     * With a drawer open, its entire inside supports closing; with it closed,
     * callers may reserve gesture starts in text editors/code/web views. */
    fun swipe(state:State,dx:Float,dy:Float,threshold:Float=48f,rtl:Boolean=false,
              startsInInteractive:Boolean=false):Event? {
        if(!dx.isFinite()||!dy.isFinite()||!threshold.isFinite()||threshold<=0f||
            abs(dx)<threshold||abs(dx)<=abs(dy)*1.6f||startsInInteractive)return null
        val logicalDx=if(rtl)-dx else dx
        return when(state.drawer){
            Drawer.HISTORY -> if(logicalDx<0f)Event.CloseDrawer else null
            Drawer.FILES -> if(logicalDx>0f)Event.CloseDrawer else null
            null -> Event.ShowDrawer(if(logicalDx>0f)Drawer.HISTORY else Drawer.FILES)
        }
    }
}

/** Process-local shared reducer host; all callers can use it from the UI
 * thread, and snapshot reads/updates remain atomic. Persistent stores are
 * authoritative after process recreation; re-seed routes from saved IDs. */
internal object SparkNavigationSession {
    @Volatile private var current=SparkNavigation.State()
    fun state():SparkNavigation.State=current
    @Synchronized fun dispatch(event:SparkNavigation.Event):SparkNavigation.State{
        current=SparkNavigation.reduce(current,event)
        return current
    }
    @Synchronized fun route(mode:SparkNavigation.Mode,id:String?):SparkNavigation.State=
        dispatch(SparkNavigation.Event.Open(SparkNavigation.Route(mode,id)))
    fun view(mode:SparkNavigation.Mode,id:String?):SparkNavigation.ViewState?=
        current.views[SparkNavigation.Route(mode,id)]
    fun lastId(mode:SparkNavigation.Mode):String?=current.last[mode]?.id
}
