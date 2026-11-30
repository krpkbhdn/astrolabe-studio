package com.github.krpkbhdn.astrolabe.ui.web

/** What a key does to the comment hint chip of the latest mark. */
internal enum class CompactKey { IGNORE, EXPAND, EXPAND_AND_INSERT, DELETE_MARKS }

/** Pure rules of the comment chip: it shows a hint and grows into the input on the first typing key. */
internal object AnnotationCommentMode {
    const val HINT = "Type to add a comment"
    private const val EDIT_HINT = "Press Q to edit comment"
    private const val ADD_HINT = "Press Q to add a comment"
    private const val DICTATE_HINT = " · hold Space to dictate"

    /** The hint line; the dictation part only when dictation is usable right now. */
    fun hint(dictationUsable: Boolean): String = if (dictationUsable) HINT + DICTATE_HINT else HINT

    /** The hint of an existing (not just drawn) mark: nothing is typed into it, Q opens the comment. */
    fun existingHint(hasComment: Boolean): String = if (hasComment) EDIT_HINT else ADD_HINT

    /** Space only expands (a hold is then picked up by the input's own dictation), printable characters expand and are typed; Ctrl/Alt/Meta chords and control keys do nothing. */
    fun onKeyDown(codePoint: Int, isSpace: Boolean, commandModified: Boolean, isDelete: Boolean = false): CompactKey = when {
        commandModified -> CompactKey.IGNORE
        // the compact hint is not a text input: Delete/Backspace remove the selected mark at once
        isDelete -> CompactKey.DELETE_MARKS
        isSpace -> CompactKey.EXPAND
        codePoint > 0 && !Character.isISOControl(codePoint) && !Character.isWhitespace(codePoint) -> CompactKey.EXPAND_AND_INSERT
        else -> CompactKey.IGNORE
    }
}
