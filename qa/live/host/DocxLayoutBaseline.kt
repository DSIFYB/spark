package dev.lumen.chat
import java.io.File

/** Exact legacy exporter control. No model or Android runtime is needed. */
fun main(args:Array<String>){
    val source=File(args[0]).readLines()
    val out=mutableListOf<String>()
    var table=false
    for((i,line) in source.withIndex()){
        if(i==0){out+="# "+line;continue}
        if(line.contains(';')){
            out+="| "+line.split(';').joinToString(" | ")+" |"
            if(!table){out+="| --- | ---: | ---: |";table=true}
        }else{
            table=false
            out+=when{
                line.startsWith("1.1. ")->"### "+line
                Regex("^[123]\\. ").containsMatchIn(line)->"## "+line
                else->line
            }
        }
    }
    File(args[1]).outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,out.joinToString("\n").trimEnd(),it)}
}
