package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.WebShape
import java.awt.event.KeyEvent

/** A saved, still editable drawing a new mark may join. */
internal data class MergeCandidate(val id: Long, val shapes: List<WebShape>, val comment: String)

/** What becomes of a freshly anchored mark: an item of its own, or a union with the saved drawings it crosses. */
internal sealed interface MarkPlacement {
    data object NewItem : MarkPlacement

    /** [targetId] takes [shapes] (union in id order, the new mark last) and [comment] (the target's own unless an absorbed one had text), [absorbed] are deleted. */
    data class Merge(val targetId: Long, val shapes: List<WebShape>, val absorbed: List<Long>, val comment: String) : MarkPlacement
}

internal object MarkMerge {
    /** Hits unknown to [candidates] are ignored; a union above [cap] shapes starts a new item instead. */
    fun decide(shape: WebShape, hits: List<Long>, candidates: List<MergeCandidate>, cap: Int): MarkPlacement {
        val byId = candidates.associateBy { it.id }
        val hit = hits.distinct().sorted().mapNotNull(byId::get)
        if (hit.isEmpty()) return MarkPlacement.NewItem
        val shapes = hit.flatMap { it.shapes } + shape
        if (shapes.size > cap) return MarkPlacement.NewItem
        val absorbed = hit.drop(1)
        val comment = if (absorbed.any { it.comment.isNotBlank() }) hit.map { it.comment }.filter { it.isNotBlank() }.joinToString("\n") else hit.first().comment
        return MarkPlacement.Merge(hit.first().id, shapes, absorbed.map { it.id }, comment)
    }
}

/** The drawn stroke's own bounds, the chip's first target before the page has reported the saved mark's box. Pure. */
internal object MarkBounds {
    private const val MARGIN = 4.0   // the page's selection margin (SHP_SEL_MARGIN)

    private const val STROKE_EDGE = 1.0   // antialiasing edge around the stroke

    private const val RING_SPOT = 14.0   // a ring is the element under the click: until the page reports its box, a small box around the click stands in

    /** Viewport css px around [points] widened by half the stroke and the margin (a ring: around its click); null for no points. */
    fun of(type: WebShape.Type, points: List<GesturePoint>, width: Double): Rect? {
        if (points.isEmpty()) return null
        val pad = if (type == WebShape.Type.RING) RING_SPOT else width / 2 + STROKE_EDGE + MARGIN
        val x0 = points.minOf { it.x }.toDouble()
        val y0 = points.minOf { it.y }.toDouble()
        return Rect(x0 - pad, y0 - pad, points.maxOf { it.x } - x0 + 2 * pad, points.maxOf { it.y } - y0 + 2 * pad)
    }
}

/**
 * The comment chip next to what it comments on: nothing, the hint of the selected mark, or the input bound to an item (null = a new SELECTION item).
 * A [Hint] is [fresh] only for the mark just drawn (typing opens the input); any later selection shows "Press Q" and arms nothing. [Card] is the
 * standard feedback card editing the saved comment of a SELECTION item.
 */
internal sealed interface ChipState {
    data object Hidden : ChipState

    data class Hint(val itemId: Long, val fresh: Boolean = true) : ChipState
    data class Input(val itemId: Long?) : ChipState
    data class Card(val itemId: Long) : ChipState
}

/** Where Q goes: the selection's card first, then the selected existing item by kind, else the old quick feedback on the element under the pointer. */
internal enum class QuickRoute {
    SELECTION_CARD, MARK_COMMENT, SELECTION_ITEM, ELEMENT_ITEM, ELEMENT_UNDER_POINTER;

    companion object {
        /** [kind] is the single selected open item's (null = none); a fresh hint keeps the old behaviour, typing is its way in. */
        fun of(commentReady: Boolean, kind: WebItemKind?, freshHint: Boolean): QuickRoute = when {
            commentReady -> SELECTION_CARD
            kind == null || freshHint -> ELEMENT_UNDER_POINTER
            kind == WebItemKind.DRAWING -> MARK_COMMENT
            kind == WebItemKind.SELECTION -> SELECTION_ITEM
            else -> ELEMENT_ITEM
        }
    }
}

/** Pure chip transitions. */
internal object ChipLifecycle {
    fun marked(itemId: Long, fresh: Boolean = true): ChipState = ChipState.Hint(itemId, fresh)

    /** Only a fresh hint turns into an input by typing. */
    fun typed(state: ChipState): ChipState = if (state is ChipState.Hint && state.fresh) ChipState.Input(state.itemId) else state

    /** A hint lives as long as what it comments on is selected (no timer): it goes with the selection, an input being typed stays. */
    fun selectionCleared(state: ChipState): ChipState = if (state is ChipState.Hint) ChipState.Hidden else state

    /** A new gesture, Esc or a saved comment ends the chip; the caller commits an open input first. */
    fun ended(): ChipState = ChipState.Hidden
}

/** Items whose shapes changed since their last annotated screenshot; shots are taken only when the feedback is sent, never per change. */
internal class ShotTracker {
    private val dirty = LinkedHashSet<Long>()

    @Synchronized fun mark(id: Long) { dirty.add(id) }

    @Synchronized fun cancel(id: Long) { dirty.remove(id) }

    /** Everything waiting for a shot, oldest first; the caller marks again what it could not shoot. */
    @Synchronized fun take(): List<Long> = dirty.toList().also { dirty.clear() }
}

/** How one annotated screenshot ended. Only an item that is still there and has no SAVED shot is missing when the user sends (a scrolled-out mark is SKIPPED, and missing too). */
internal enum class ShotOutcome {
    SAVED, SKIPPED, BUSY, FAILED;

    companion object {
        const val MISSING_NOTICE = "Some marks were sent without a screenshot"

        /** The one notice a send gets when a shot of [outcomes] (live items only) is missing; null when every shot was taken. */
        fun sendNotice(outcomes: List<ShotOutcome>): String? = if (outcomes.any { it != SAVED }) MISSING_NOTICE else null
    }
}

/** A comment text to write to the item it belongs to. */
internal data class PendingComment(val itemId: Long, val text: String)

internal object CommentCommit {
    /** The text to write when the chip ends or autosaves: only an input bound to an item has one, and an unchanged text needs no write. */
    fun pending(state: ChipState, text: String, lastSaved: String): PendingComment? =
        boundItem(state)?.takeIf { text != lastSaved }?.let { PendingComment(it, text) }

    private fun boundItem(state: ChipState): Long? = (state as? ChipState.Input)?.itemId ?: (state as? ChipState.Card)?.itemId

    /** What Esc writes back: the baseline, only when an autosave already replaced it. */
    fun revert(state: ChipState, baseline: String, lastSaved: String): PendingComment? =
        (state as? ChipState.Input)?.itemId?.takeIf { lastSaved != baseline }?.let { PendingComment(it, baseline) }
}

/** Pure rules of selecting saved marks. */
internal object MarkSelection {
    /** A plain click selects only [hit]; Ctrl toggles it in or out of the set. */
    fun click(selected: Set<Long>, hit: Long, ctrl: Boolean): Set<Long> = when {
        !ctrl -> setOf(hit)
        hit in selected -> selected - hit
        else -> selected + hit
    }

    /** Delete and Backspace remove the selected marks when nothing else (a text input) owns the key. */
    fun deletesOnKey(key: Int, shift: Boolean, selected: Boolean, textFocused: Boolean): Boolean =
        selected && !shift && !textFocused && (key == KeyEvent.VK_DELETE || key == KeyEvent.VK_BACK_SPACE)
}
