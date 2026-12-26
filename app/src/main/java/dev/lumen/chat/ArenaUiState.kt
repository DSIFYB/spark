package dev.lumen.chat

/** Bounded, non-secret Arena UI state and responsive chooser dimensions. No API,
 * execution lease or model request belongs in these geometry/state helpers. */
internal object ArenaUiState {
    data class ChooserSize(val widthDp:Int,val heightDp:Int)

    fun restoreSelection(ids:List<String>?):List<String> = ids.orEmpty().asSequence()
        .filter { it.isNotBlank() && it.length<=512 && it.none(Char::isISOControl) }
        .distinct().take(3).toList()

    /** Never impose a minimum dialog width larger than the actual window. Native
     * layout puts the model list in the weighted remaining height. */
    fun chooserSize(widthDp:Int,heightDp:Int):ChooserSize = ChooserSize(
        (widthDp.coerceAtLeast(1)-24).coerceIn(1,520),
        (heightDp.coerceAtLeast(1)-24).coerceIn(1,560)
    )
}
