package dev.lumen.chat

/** Pure sizing policy. Pixel values are measured after density/font scaling.
 * The native composer has a two-row fallback; no tool is hidden to force one line. */
internal object ChatChromeSizing {
    data class ComposerLayout(
        val editorWidth:Int,val inline:Boolean,val splitTools:Boolean,val splitTrailing:Boolean
    )

    fun composerLayout(available:Int,leading:Int,tools:Int,trailing:Int,minimumInput:Int,
                       hasEditor:Boolean,reserveTools:Int=0):ComposerLayout {
        val width=available.coerceAtLeast(0)
        val start=leading.coerceAtLeast(0).toLong()
        val middle=tools.coerceAtLeast(0).toLong()
        val end=trailing.coerceAtLeast(0).toLong()
        val splitTools=start+middle>width
        val splitTrailing=start+middle+end>width
        val inline=hasEditor&&!splitTrailing&&
            width.toLong()>=start+middle+end+minimumInput.coerceAtLeast(0)+reserveTools.coerceAtLeast(0)
        val input=when{
            !hasEditor->0
            inline->(width-start-middle-end).toInt()
            else->width
        }
        return ComposerLayout(input,inline,splitTools,splitTrailing)
    }

    fun editorLimit(height:Int,padding:Int,controls:Int):Int =
        (height-padding-controls).coerceAtLeast(0)

    /** The worst measured label controls all tab layouts together. */
    fun stackNavigation(width:Int,count:Int,maxInlineWidth:Int):Boolean =
        count>0&&width.coerceAtLeast(0).toLong()<count.toLong()*maxInlineWidth.coerceAtLeast(0)

    /** API26-29 fallback excludes fixed system bars, unlike the old
     * full decor-frame delta. No hidden keyboard polling or IME consumption. */
    fun legacyImeVisible(decor:Int,visible:Int,bars:Int,threshold:Int):Boolean =
        decor>0&&visible>0&&decor.toLong()-visible.toLong()-bars.coerceAtLeast(0)>threshold.coerceAtLeast(0)

    fun composerLeft(width:Int,start:Int,childWidth:Int,rtl:Boolean):Int =
        if(rtl)width-start-childWidth else start

    // Kept only for the historical 1.1/1.3 acceptance fixtures.
    fun condenseComposer(
        available:Int,tools:Int,minimumInput:Int,fontScale:Float,focused:Boolean,hasDraft:Boolean,
        hasMode:Boolean,deepResearch:Boolean,attachments:Boolean
    ):Boolean = fontScale<=1.2f&&!focused&&!hasDraft&&!hasMode&&!deepResearch&&!attachments&&
        available.toLong()>=tools.toLong()+minimumInput

    fun fitSourceAction(available:Int, actionWidths:Int, sourceWidth:Int):Boolean =
        available.toLong()>=actionWidths.toLong()+sourceWidth
}
