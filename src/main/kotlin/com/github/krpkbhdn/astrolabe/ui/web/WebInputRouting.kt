package com.github.krpkbhdn.astrolabe.ui.web

/** Where a pointer event on the web canvas goes. */
internal enum class PointerRoute {
    /** Forwarded to the page as real mouse input. */
    PAGE,

    /** A drawing or select tool owns the mouse. */
    TOOL,

    /** The page is locked: only the inspector is driven. */
    LOCKED,

    /** Swallowed: a user capture is in progress. */
    BLOCKED,
}

/** Pure routing of canvas input. A background annotated shot, the region overlay and a page that is still blank never block the pointer. */
internal object InputRouting {
    fun route(tool: WebTool, interaction: Boolean, shooting: Boolean): PointerRoute = when {
        shooting -> PointerRoute.BLOCKED
        tool != WebTool.POINTER -> PointerRoute.TOOL
        !interaction -> PointerRoute.LOCKED
        else -> PointerRoute.PAGE
    }
}
