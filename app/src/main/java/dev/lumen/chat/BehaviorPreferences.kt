package dev.lumen.chat

import android.content.Context
import android.content.SharedPreferences

/** UI-controlled style, independent from model identity, API endpoint, and chat data. */
enum class BehaviorTone { DEFAULT, PROFESSIONAL, FRIENDLY, EFFICIENT }
enum class BehaviorLevel { LESS, DEFAULT, MORE }
data class BehaviorProfile(
    val tone: BehaviorTone = BehaviorTone.DEFAULT,
    val friendliness: BehaviorLevel = BehaviorLevel.DEFAULT,
    val enthusiasm: BehaviorLevel = BehaviorLevel.DEFAULT,
    val structure: BehaviorLevel = BehaviorLevel.DEFAULT,
    val emoji: BehaviorLevel = BehaviorLevel.DEFAULT
)

object BehaviorPreferences {
    private const val PREFS = "lumen_behavior_v1"
    const val MAX_STYLE_CHARS = 640
    // The existing custom prompt editor accepts 8000 characters. Never cut that prompt to
    // make room for an optional style preference, even if an old/imported prompt is longer.
    const val MAX_MERGED_CHARS = 8000 + MAX_STYLE_CHARS + 2

    private fun prefs(context: Context): SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private inline fun <reified E: Enum<E>> read(prefs: SharedPreferences,key: String,default: E): E =
        runCatching { prefs.getString(key,null)?.let { enumValueOf<E>(it) } }.getOrNull() ?: default

    fun load(context: Context): BehaviorProfile {
        val p=prefs(context)
        return BehaviorProfile(
            tone=read(p,"tone",BehaviorTone.DEFAULT),
            friendliness=read(p,"friendliness",BehaviorLevel.DEFAULT),
            enthusiasm=read(p,"enthusiasm",BehaviorLevel.DEFAULT),
            structure=read(p,"structure",BehaviorLevel.DEFAULT),
            emoji=read(p,"emoji",BehaviorLevel.DEFAULT)
        )
    }

    fun save(context: Context, profile: BehaviorProfile) {
        val editor=prefs(context).edit()
        fun set(key:String,value:Enum<*>,default:Enum<*>) {
            if(value==default)editor.remove(key) else editor.putString(key,value.name)
        }
        set("tone",profile.tone,BehaviorTone.DEFAULT)
        set("friendliness",profile.friendliness,BehaviorLevel.DEFAULT)
        set("enthusiasm",profile.enthusiasm,BehaviorLevel.DEFAULT)
        set("structure",profile.structure,BehaviorLevel.DEFAULT)
        set("emoji",profile.emoji,BehaviorLevel.DEFAULT)
        editor.apply()
    }

    /** Short, explicitly selected style hints only. Default must emit literally no instruction. */
    fun instructions(profile:BehaviorProfile):String {
        val hints=buildList {
            when(profile.tone){
                BehaviorTone.DEFAULT -> Unit
                BehaviorTone.PROFESSIONAL -> add("Use a professional, polished tone.")
                BehaviorTone.FRIENDLY -> add("Use a friendly, conversational tone.")
                BehaviorTone.EFFICIENT -> add("Be concise and direct.")
            }
            when(profile.friendliness){
                BehaviorLevel.LESS -> add("Keep warmth understated.")
                BehaviorLevel.DEFAULT -> Unit
                BehaviorLevel.MORE -> add("Be warmer and more personable.")
            }
            when(profile.enthusiasm){
                BehaviorLevel.LESS -> add("Keep enthusiasm understated.")
                BehaviorLevel.DEFAULT -> Unit
                BehaviorLevel.MORE -> add("Show more enthusiasm when appropriate.")
            }
            when(profile.structure){
                BehaviorLevel.LESS -> add("Prefer prose; use headings and lists only when useful.")
                BehaviorLevel.DEFAULT -> Unit
                BehaviorLevel.MORE -> add("Use clear headings and lists when useful.")
            }
            when(profile.emoji){
                BehaviorLevel.LESS -> add("Avoid emoji unless requested.")
                BehaviorLevel.DEFAULT -> Unit
                BehaviorLevel.MORE -> add("Use occasional relevant emoji when appropriate.")
            }
        }
        if(hints.isEmpty())return ""
        val text="Style preferences (where consistent with your instructions and the user's request): "+hints.joinToString(" ")
        check(text.length<=MAX_STYLE_CHARS)
        return text
    }

    /** Merge into a per-request settings snapshot, never save it as the user's custom prompt.
     * User's original prompt stays byte-for-byte unchanged and takes precedence over style hints. */
    fun merge(systemPrompt:String,profile:BehaviorProfile):String {
        val extra=instructions(profile)
        if(extra.isEmpty())return systemPrompt
        if(systemPrompt.isEmpty())return extra
        if(systemPrompt.length>MAX_MERGED_CHARS-extra.length-2)return systemPrompt
        return systemPrompt+"\n\n"+extra
    }
}
