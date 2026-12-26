#!/usr/bin/env bash
# Focused verification of the visual preference and palette.
# Optional first arg: exact compiled app.jar to test the packaged classes.
set -euo pipefail
cd "$(dirname "$0")/.."
TC="${LUMEN_TOOLCHAIN:-../spark-toolchain}"
C="$TC/compiler"
T="$(mktemp -d)"
trap 'rm -rf "$T"' EXIT
cat > "$T/Context.kt" <<'STUB'
package android.content

import android.content.res.Resources

interface SharedPreferences {
    fun getString(key:String,default:String?):String?
    fun edit():Editor
    interface Editor {
        fun putString(key:String,value:String):Editor
        fun commit():Boolean
    }
}
class Context(private val namespaces:MutableMap<String,MutableMap<String,String>> = linkedMapOf()) {
    val applicationContext:Context get()=this
    val resources=Resources()
    var failWrites=false
    fun restarted()=Context(namespaces.mapValuesTo(linkedMapOf()){(_,v)->v.toMutableMap()})
    fun contains(namespace:String,key:String)=namespaces[namespace]?.containsKey(key)==true
    fun getSharedPreferences(name:String,mode:Int):SharedPreferences=Preferences(this,name)
    companion object{const val MODE_PRIVATE=0}
    private class Preferences(private val context:Context,private val name:String):SharedPreferences{
        override fun getString(key:String,default:String?):String?=context.namespaces[name]?.get(key)?:default
        override fun edit():SharedPreferences.Editor=Editor(context,name)
    }
    private class Editor(private val context:Context,private val name:String):SharedPreferences.Editor{
        private val staged=linkedMapOf<String,String>()
        override fun putString(key:String,value:String):SharedPreferences.Editor=apply{staged[key]=value}
        override fun commit():Boolean{
            if(context.failWrites)return false
            context.namespaces.getOrPut(name){linkedMapOf()}.putAll(staged)
            return true
        }
    }
}
STUB
cat > "$T/Resources.kt" <<'STUB'
package android.content.res
import android.os.LocaleList
class Resources(val configuration:Configuration=Configuration())
class Configuration(val locales:LocaleList=LocaleList())
STUB
cat > "$T/LocaleList.kt" <<'STUB'
package android.os
import java.util.Locale
class LocaleList {
    operator fun get(index:Int):Locale?=if(index==0)Locale.ENGLISH else null
}
STUB
D=app/src/main/java/dev/lumen/chat
CP="$C/stdlib.jar"
if [[ $# == 0 ]]; then
    INPUTS=("$D/SparkDesignTokens.kt" "$D/SparkLocale.kt" "$D/SparkVisualStyle.kt")
else
    APP="$(realpath "$1")"
    CP="$CP:$APP"
    INPUTS=("-Xfriend-paths=$APP")
fi
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -d "$T/appearance.jar" \
    "$T/Context.kt" "$T/Resources.kt" "$T/LocaleList.kt" "${INPUTS[@]}" qa/jvm/Spark231AppearanceChecks.kt
java -cp "$T/appearance.jar:$CP" dev.lumen.chat.Spark231AppearanceChecksKt
