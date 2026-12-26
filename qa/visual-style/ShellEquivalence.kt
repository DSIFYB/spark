package dev.lumen.chat

import java.io.File
import java.net.URLClassLoader

fun main(args:Array<String>){
    require(args.size>=3)
    fun loader(path:String)=URLClassLoader(arrayOf(File(path).toURI().toURL()),Thread.currentThread().contextClassLoader)
    fun wrapper(classLoader:ClassLoader,source:String,dark:Boolean,style:Boolean):String {
        val cl=classLoader.loadClass("dev.lumen.chat.InlineWidgetMarkup")
        val instance=cl.getField("INSTANCE").get(null)
        val fn=cl.methods.single{it.name=="page"}
        return (if(fn.parameterCount==2)fn.invoke(instance,source,dark)else fn.invoke(instance,source,dark,style)) as String
    }
    val fixtures=listOf(
        "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 200 200\"><circle cx=\"100\" cy=\"100\" r=\"30\" fill=\"none\" stroke=\"red\"/></svg>",
        """<style>button{background:#e2a}body{font-family:serif}</style><label>Radius <input type="range" min="1" max="10"></label><button>Reset</button><table><tr><th>Data</th></tr><tr><td>12</td></tr></table>"""
    )+args.drop(3).map{File(it).readText()}
    loader(args[0]).use{baseline->loader(args[1]).use{initial->loader(args[2]).use{final->
        for(source in fixtures)for(dark in listOf(false,true)){
            check(wrapper(initial,source,dark,true)==wrapper(final,source,dark,true)){"Inline preview is not byte-identical"}
            check(wrapper(baseline,source,dark,false)==wrapper(final,source,dark,false)){"Standalone preview diverged from original shell"}
        }
    }}}
    println("PASS exact shell equivalence (model prompt intentionally strengthened); ${fixtures.size*2} inline shells byte-identical first/final; same ${fixtures.size*2} standalone preview shells byte-identical original/final")
}
