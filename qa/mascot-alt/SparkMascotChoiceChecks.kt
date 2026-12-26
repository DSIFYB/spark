package dev.lumen.chat

import android.content.Context
import android.content.res.AssetManager
import java.io.File

fun main(args:Array<String>){
    val dir=File(args[0]);val assets=AssetManager(File(args[1]));val context=Context(dir,assets)
    val classic=SparkMascotVariant.CLASSIC;val anime=SparkMascotVariant.ANIME_C
    when(args[2]){
        "write"->{
            check(SparkMascotPreferences.current(context)==classic)
            check(!dir.exists()||dir.listFiles().isNullOrEmpty()) // no migration/write on startup
            check(assets.opens==0)
            check(SparkMascotPreferences.save(context,anime))
            check(SparkMascotPreferences.current(context)==anime)
            check(assets.opens==0) // selection persistence never decodes or calls network
            check(!SparkMascotPreferences.save(Context(dir,assets,denyWrite=true),classic))
            check(SparkMascotPreferences.current(context)==anime)
            check(SparkMascotPreferences.current(Context(dir,assets,wrongType=true))==classic)
            val first=checkNotNull(SparkAlternateMascotArtwork.load(context))
            check(first.width==1024&&first.height==1536&&first.hasAlpha())
            check(first===SparkAlternateMascotArtwork.load(Context(dir,assets)))
            check(assets.opens==2)
            println("PASS initial Classic, explicit Anime commit, reject failed commit, wrong type fallback; one shared bounded asset decode")
        }
        "restore"->{
            check(SparkMascotPreferences.current(context)==anime)
            check(SparkMascotPreferences.save(context,classic))
            check(assets.opens==0)
            println("PASS fresh JVM restores Anime and switches to Classic without decoding")
        }
        "classic"->{
            check(SparkMascotPreferences.current(context)==classic)
            check(assets.opens==0)
            context.getSharedPreferences("spark_visual",0).edit().putString("agent_mascot","future_variant").commit()
            check(SparkMascotPreferences.current(context)==classic)
            println("PASS fresh JVM restores Classic; unknown future preference falls back")
        }
        "missing"->{
            check(SparkAlternateMascotArtwork.load(context)==null)
            check(SparkAlternateMascotArtwork.load(Context(dir,assets))==null)
            check(assets.opens==1)
            println("PASS missing asset returns unavailable once, no repeated decode")
        }
        else->error("Unknown test")
    }
}
