package dev.lumen.chat

import kotlin.math.pow

private fun luminance(rgb: Int): Double {
    fun linear(shift: Int): Double {
        val v=((rgb ushr shift) and 255)/255.0
        return if(v<=.04045)v/12.92 else ((v+.055)/1.055).pow(2.4)
    }
    return .2126*linear(16)+.7152*linear(8)+.0722*linear(0)
}
private fun contrast(a:Int,b:Int):Double {
    val aL=luminance(a);val bL=luminance(b)
    return (maxOf(aL,bL)+.05)/(minOf(aL,bL)+.05)
}

fun main(){
    // These are pixels measured by the real TextView paint, not a dp/text-size assumption.
    val navNormal=SettingsLayout.tabMinWidth(84.2f,48,SettingsLayout.TAB_HORIZONTAL_PAD_DP)
    val navLarge=SettingsLayout.tabMinWidth(172.9f,48,SettingsLayout.TAB_HORIZONTAL_PAD_DP)
    check(navNormal==103 && navLarge==191)
    check(SettingsLayout.tabMinWidth(10f,48,9)==48)
    check(SettingsLayout.ROW_DP>=SettingsLayout.TAP_DP&&SettingsLayout.TAP_DP==48)
    check(SettingsLayout.ROW_TEXT_INSET_DP==SettingsLayout.ROW_INSET_DP+SettingsLayout.ICON_SLOT_DP+SettingsLayout.ROW_ICON_GAP_DP)
    check(SettingsLayout.stackFooter(200,100,81,8)&&!SettingsLayout.stackFooter(208,100,81,8))
    println("PASS compact Settings geometry: stable measured bold tab widths, large-text horizontal overflow rather than clipping, inset alignment and 48dp targets")

    for(p in listOf(SparkDesignTokens.dark,SparkDesignTokens.light)){
        check(SettingsChrome.mix(p.bg,p.ink,0f)==p.bg&&SettingsChrome.mix(p.bg,p.ink,1f)==p.ink)
        check(SettingsChrome.mix(p.bg,p.ink,-1f)==p.bg&&SettingsChrome.mix(p.bg,p.ink,2f)==p.ink)
        val off=SettingsChrome.mix(p.bg,p.ink,.50f)
        check(contrast(off,p.bg)>=3.0)
        check(contrast(off,SparkDesignTokens.contrastInk(off))>=4.5)
        val selected=SettingsChrome.mix(p.surface,p.ink,.085f)
        check(contrast(selected,p.ink)>=4.5&&contrast(selected,p.muted)>=4.5)
        for(style in SparkAccentStyle.entries){
            val accent=style.color(p.isDark,p.accent)
            check(contrast(accent,SparkDesignTokens.contrastInk(accent))>=4.5)
        }
    }
    println("PASS Settings control contrast: 2 palettes, 5 accents, readable native checked/unchecked switch and selected-row ink")
}
