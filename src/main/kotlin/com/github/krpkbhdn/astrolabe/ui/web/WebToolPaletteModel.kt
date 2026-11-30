package com.github.krpkbhdn.astrolabe.ui.web

/** Pure layout and enabling rules of [WebToolPalette]. */
object WebToolPaletteModel {
    const val LOCK_KEY = 'L'

    /** Tools in display order; the palette puts a divider after each group. */
    val toolGroups: List<List<WebTool>> = listOf(
        listOf(WebTool.POINTER, WebTool.SELECT),
        listOf(WebTool.PEN, WebTool.RECT, WebTool.ELLIPSE, WebTool.ARROW, WebTool.RING),
    )

    /** Only Pointer works on a blank page; a locked page ignores the mouse, so Pointer (interact) is off there. */
    fun toolEnabled(tool: WebTool, pageReady: Boolean, locked: Boolean): Boolean =
        if (tool == WebTool.POINTER) !locked else pageReady

    /** A page is loaded (not blank, not about:); the palette reads this from the observed page state so it enables as soon as the page opens. */
    fun pageReady(url: String): Boolean = url.isNotBlank() && !url.startsWith("about:")

    fun attachTooltip(on: Boolean): String = "Attach screenshots: ${if (on) "on" else "off"} - marks and picked elements ${if (on) "carry" else "carry no"} a screenshot"

    fun tooltip(tool: WebTool): String = "${tool.label} - ${tool.hint}"
}
