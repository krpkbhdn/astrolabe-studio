package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotArea
import java.awt.event.InputEvent
import java.awt.event.KeyEvent

/** What a plain key on the focused web canvas asks for; [WebState.perform] carries it out. */
sealed interface WebAction {
    data object TogglePick : WebAction
    data object Reload : WebAction
    data object HardReload : WebAction
    data object StickyPick : WebAction
    data object QuickFeedback : WebAction
    data object ToggleOverlays : WebAction
    data object ToggleLock : WebAction
    data object Rotate : WebAction
    data object ZoomFit : WebAction
    data object Zoom100 : WebAction
    data object ZoomIn : WebAction
    data object ZoomOut : WebAction
    data object CloseMenu : WebAction
    data object StopPick : WebAction
    data object StartRegion : WebAction
    data object CancelRegion : WebAction
    data object EscapeAnnotation : WebAction
    data object CommentSelection : WebAction
    data object DeleteMarks : WebAction
    data class SelectTool(val tool: WebTool) : WebAction
    data class Screenshot(val area: ShotArea) : WebAction
    data class ToggleGroup(val group: OverlayGroup) : WebAction
}

/**
 * The app modes that decide what a key means; [menuOpen] is a context menu or popover, [regionSelecting] the screenshot region overlay,
 * [annotating] a tool, drag, drawing or selection that Esc can end, [commentReady] a selection Enter may comment on.
 */
data class HotKeyModes(
    val interaction: Boolean = true,
    val picking: Boolean = false,
    val menuOpen: Boolean = false,
    val regionSelecting: Boolean = false,
    val annotating: Boolean = false,
    val commentReady: Boolean = false,
    val marksSelected: Boolean = false,
)

/** [swallow]: the key was taken (or is the typed/released echo of one that was), so the page must not see it. */
data class HotKeyOutcome(val action: WebAction?, val swallow: Boolean)

/** Plain-key map of the web canvas; any chord with Ctrl/Alt/Meta is not ours, and nothing fires while the page edits text (unless the page is locked). */
object WebHotKeys {
    private const val FOREIGN_MODIFIERS = InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK or InputEvent.META_DOWN_MASK
    private val GROUPS = OverlayGroup.entries.associateBy { it.key }

    fun resolve(key: Int, modifiers: Int, modes: HotKeyModes, pageEditing: Boolean): WebAction? {
        if (key == KeyEvent.VK_F5) return reloadKey(modifiers)   // not a printable key: works while the page edits text too
        if (modifiers and FOREIGN_MODIFIERS != 0) return null
        if (pageEditing && modes.interaction) return null
        val shift = modifiers and InputEvent.SHIFT_DOWN_MASK != 0
        if (key == KeyEvent.VK_ESCAPE) return if (shift) null else escape(modes)
        if (key == KeyEvent.VK_ENTER && modes.commentReady && !shift) return WebAction.CommentSelection
        if (MarkSelection.deletesOnKey(key, shift, modes.marksSelected, textFocused = false)) return WebAction.DeleteMarks
        return globalKey(key, shift)
    }

    /** F5 reloads, Ctrl+F5 or Shift+F5 reload without the cache; Alt/Meta chords are the system's. (Ctrl+Shift+R is the app's Run shortcut.) */
    private fun reloadKey(modifiers: Int): WebAction? = when {
        modifiers and (InputEvent.ALT_DOWN_MASK or InputEvent.META_DOWN_MASK) != 0 -> null
        modifiers and (InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK) != 0 -> WebAction.HardReload
        else -> WebAction.Reload
    }

    /** Nearest thing to close first, in the order [escapeStep] defines; null leaves Esc to the page. */
    private fun escape(modes: HotKeyModes): WebAction? = when (
        escapeStep(EscapeState(modes.regionSelecting, modes.menuOpen, false, modes.picking, modes.annotating))
    ) {
        EscapeStep.REGION -> WebAction.CancelRegion
        EscapeStep.POPOVER -> WebAction.CloseMenu
        EscapeStep.PICK -> WebAction.StopPick
        EscapeStep.GESTURE, EscapeStep.SELECTION, EscapeStep.TOOL_TO_POINTER -> WebAction.EscapeAnnotation
        EscapeStep.PASS_TO_PAGE -> null
    }

    private fun globalKey(key: Int, shift: Boolean): WebAction? = when (key) {
        KeyEvent.VK_I -> if (shift) WebAction.StickyPick else WebAction.TogglePick
        KeyEvent.VK_0 -> if (shift) WebAction.Zoom100 else WebAction.ZoomFit
        KeyEvent.VK_EQUALS, KeyEvent.VK_PLUS, KeyEvent.VK_ADD -> WebAction.ZoomIn
        KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT -> WebAction.ZoomOut
        KeyEvent.VK_S -> WebAction.Screenshot(if (shift) ShotArea.WholePage else ShotArea.Visible)
        else -> if (shift) null else plainKey(key)
    }

    private fun plainKey(key: Int): WebAction? = when (key) {
        KeyEvent.VK_Q -> WebAction.QuickFeedback
        KeyEvent.VK_O -> WebAction.ToggleOverlays
        WebToolPaletteModel.LOCK_KEY.code -> WebAction.ToggleLock
        KeyEvent.VK_T -> WebAction.Rotate
        KeyEvent.VK_R -> WebAction.StartRegion
        in KeyEvent.VK_1..KeyEvent.VK_5 -> GROUPS[('0' + (key - KeyEvent.VK_0))]?.let(WebAction::ToggleGroup)
        else -> WebTool.entries.firstOrNull { it.key.code == key }?.let(WebAction::SelectTool)
    }
}

/** What the canvas holds that Esc could end; see [escapeStep]. */
data class EscapeState(
    val regionActive: Boolean = false,
    val popoverOpen: Boolean = false,
    val gestureInProgress: Boolean = false,
    val pickActive: Boolean = false,
    val selectionNonEmpty: Boolean = false,
    val tool: WebTool = WebTool.POINTER,
)


enum class EscapeStep { REGION, POPOVER, GESTURE, PICK, SELECTION, TOOL_TO_POINTER, PASS_TO_PAGE }

/** The first applicable step, nearest thing first; PASS_TO_PAGE leaves Esc to the page. */
fun escapeStep(state: EscapeState): EscapeStep = when {
    state.regionActive -> EscapeStep.REGION
    state.popoverOpen -> EscapeStep.POPOVER
    state.gestureInProgress -> EscapeStep.GESTURE
    state.pickActive -> EscapeStep.PICK
    state.selectionNonEmpty -> EscapeStep.SELECTION
    state.tool != WebTool.POINTER -> EscapeStep.TOOL_TO_POINTER
    else -> EscapeStep.PASS_TO_PAGE
}

/** Remembers which key presses became actions so their typed and released events (and auto-repeats) never reach the page; a typed event not right after a consumed press (IME commit, dead key) is the page's. */
class HotKeyGuard {
    private val consumed = mutableSetOf<Int>()
    private var typedFollowsConsumed = false

    fun onKey(awtId: Int, keyCode: Int, modifiers: Int, modes: HotKeyModes, pageEditing: Boolean): HotKeyOutcome = when (awtId) {
        KeyEvent.KEY_PRESSED -> pressed(keyCode, modifiers, modes, pageEditing)
        KeyEvent.KEY_TYPED -> HotKeyOutcome(null, typedFollowsConsumed.also { typedFollowsConsumed = false })
        KeyEvent.KEY_RELEASED -> HotKeyOutcome(null, consumed.remove(keyCode).also { typedFollowsConsumed = false })
        else -> HotKeyOutcome(null, false)
    }

    fun reset() {
        consumed.clear()
        typedFollowsConsumed = false
    }

    private fun pressed(keyCode: Int, modifiers: Int, modes: HotKeyModes, pageEditing: Boolean): HotKeyOutcome {
        if (keyCode in consumed) {
            typedFollowsConsumed = true
            return HotKeyOutcome(null, true)
        }
        val action = WebHotKeys.resolve(keyCode, modifiers, modes, pageEditing)
        typedFollowsConsumed = action != null
        if (action != null) consumed += keyCode
        return HotKeyOutcome(action, action != null)
    }
}
