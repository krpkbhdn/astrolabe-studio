package com.github.krpkbhdn.astrolabe.ui.web

/** The active tool of the web canvas; [key] is its plain hotkey, [isDrag] says whether it is drawn by a press-drag-release. */
enum class WebTool(val label: String, val hint: String, val key: Char, val isDrag: Boolean) {
    POINTER("Pointer", "Interact with the page", 'V', false),
    SELECT("Select area", "Drag a box around an area to comment on", 'M', true),
    PEN("Pen", "Draw a freehand stroke", 'P', true),
    RECT("Rectangle", "Drag a rectangle, Shift for a square", 'B', true),
    ELLIPSE("Ellipse", "Drag an ellipse, Shift for a circle", 'E', true),
    ARROW("Arrow", "Drag an arrow, Shift snaps to 45 degrees", 'A', true),
    RING("Ring", "Click to ring the element under the cursor", 'C', false),
;
}
