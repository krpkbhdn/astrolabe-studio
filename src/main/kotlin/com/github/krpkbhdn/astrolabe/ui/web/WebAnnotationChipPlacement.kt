package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/** Where the comment chip goes in the canvas (all values in the same unit, canvas pixels). Pure. */
internal object ChipPlacement {
    /** Whether the chip is shown at all: only while any part of [mark] is on the canvas. */
    fun visible(mark: Rect, canvas: Size): Boolean = mark.overlaps(Rect(0f, 0f, canvas.width, canvas.height))

    /**
     * The chip's top-left next to [mark]: just below it and left-aligned, else just above it, else beside it, else inside the mark's visible
     * part (a mark as big as the canvas); always inside the canvas and clear of [keepOut] (the palette) whenever the canvas has room for
     * that. Null only when [mark] is not on the canvas at all (scrolled out: the chip hides); a mark that is on it always gets a place.
     */
    fun place(mark: Rect, canvas: Size, chip: Size, keepOut: Rect?, gap: Float): Offset? {
        val area = Rect(0f, 0f, canvas.width, canvas.height)
        if (!visible(mark, canvas)) return null
        val maxX = (canvas.width - chip.width).coerceAtLeast(0f)
        val maxY = (canvas.height - chip.height).coerceAtLeast(0f)
        val x = mark.left.coerceIn(0f, maxX)
        val outside = listOf(
            Offset(x, mark.bottom + gap),
            Offset(x, mark.top - gap - chip.height),
            Offset((mark.right + gap).coerceAtMost(maxX), mark.top.coerceIn(0f, maxY)),
            Offset((mark.left - gap - chip.width).coerceAtLeast(0f), mark.top.coerceIn(0f, maxY)),
        )
        outside.firstOrNull { fits(Rect(it, chip), area, mark, keepOut) }?.let { return it }
        // the mark leaves no room around it: sit on its visible part, top-left first, then bottom-left, still clear of the palette
        val seen = mark.intersect(area)
        val inside = listOf(
            Offset((seen.left + gap).coerceIn(0f, maxX), (seen.top + gap).coerceIn(0f, maxY)),
            Offset((seen.left + gap).coerceIn(0f, maxX), (seen.bottom - gap - chip.height).coerceIn(0f, maxY)),
        )
        inside.firstOrNull { fits(Rect(it, chip), area, null, keepOut) }?.let { return it }
        return Offset(inside[0].x, aboveKeepOut(inside[0].y, chip, keepOut, gap, maxY))
    }

    /** [y] moved above [keepOut] when the chip at [y] would sit on it; the last resort, never off the canvas. */
    private fun aboveKeepOut(y: Float, chip: Size, keepOut: Rect?, gap: Float, maxY: Float): Float =
        if (keepOut != null && y + chip.height > keepOut.top) (keepOut.top - gap - chip.height).coerceIn(0f, maxY) else y

    private fun fits(chip: Rect, area: Rect, mark: Rect?, keepOut: Rect?): Boolean =
        chip.left >= area.left && chip.top >= area.top && chip.right <= area.right && chip.bottom <= area.bottom &&
            (mark == null || !chip.overlaps(mark)) && (keepOut == null || !chip.overlaps(keepOut))
}
