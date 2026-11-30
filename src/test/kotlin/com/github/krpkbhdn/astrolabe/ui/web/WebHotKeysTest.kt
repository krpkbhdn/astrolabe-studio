package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotArea
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebHotKeysTest {
    private val idle = HotKeyModes()
    private val none = 0
    private val shift = InputEvent.SHIFT_DOWN_MASK

    private fun resolve(key: Int, modifiers: Int = none, modes: HotKeyModes = idle, editing: Boolean = false) =
        WebHotKeys.resolve(key, modifiers, modes, editing)

    @Test
    fun `plain keys map to their actions`() {
        assertThat(resolve(KeyEvent.VK_I)).isEqualTo(WebAction.TogglePick)
        assertThat(resolve(KeyEvent.VK_I, shift)).isEqualTo(WebAction.StickyPick)
        assertThat(resolve(KeyEvent.VK_Q)).isEqualTo(WebAction.QuickFeedback)
        assertThat(resolve(KeyEvent.VK_O)).isEqualTo(WebAction.ToggleOverlays)
        assertThat(resolve(KeyEvent.VK_L)).isEqualTo(WebAction.ToggleLock)
        assertThat(resolve(KeyEvent.VK_T)).isEqualTo(WebAction.Rotate)
        assertThat(resolve(KeyEvent.VK_0)).isEqualTo(WebAction.ZoomFit)
        assertThat(resolve(KeyEvent.VK_0, shift)).isEqualTo(WebAction.Zoom100)
        assertThat(resolve(KeyEvent.VK_EQUALS, shift)).isEqualTo(WebAction.ZoomIn)
        assertThat(resolve(KeyEvent.VK_MINUS)).isEqualTo(WebAction.ZoomOut)
        assertThat(resolve(KeyEvent.VK_1)).isEqualTo(WebAction.ToggleGroup(OverlayGroup.INSPECT))
        assertThat(resolve(KeyEvent.VK_5)).isEqualTo(WebAction.ToggleGroup(OverlayGroup.CONTRAST))
        assertThat(resolve(KeyEvent.VK_6)).isNull()
        assertThat(resolve(KeyEvent.VK_1, shift)).isNull()
    }

    @Test
    fun `S takes a screenshot of the visible part, Shift+S of the whole page and R starts a region`() {
        assertThat(resolve(KeyEvent.VK_S)).isEqualTo(WebAction.Screenshot(ShotArea.Visible))
        assertThat(resolve(KeyEvent.VK_S, shift)).isEqualTo(WebAction.Screenshot(ShotArea.WholePage))
        assertThat(resolve(KeyEvent.VK_R)).isEqualTo(WebAction.StartRegion)
        assertThat(resolve(KeyEvent.VK_R, shift)).isNull()
        assertThat(resolve(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK)).isNull()
        assertThat(resolve(KeyEvent.VK_S, editing = true)).isNull()
    }

    @Test
    fun `a chord with Ctrl Alt or Meta passes through`() {
        listOf(InputEvent.CTRL_DOWN_MASK, InputEvent.ALT_DOWN_MASK, InputEvent.META_DOWN_MASK).forEach {
            assertThat(resolve(KeyEvent.VK_I, it)).isNull()
            assertThat(resolve(KeyEvent.VK_ESCAPE, it, HotKeyModes(menuOpen = true))).isNull()
        }
    }

    @Test
    fun `nothing fires while the page edits text unless the page is locked`() {
        assertThat(resolve(KeyEvent.VK_I, editing = true)).isNull()
        assertThat(resolve(KeyEvent.VK_ESCAPE, modes = HotKeyModes(menuOpen = true), editing = true)).isNull()
        assertThat(resolve(KeyEvent.VK_I, modes = HotKeyModes(interaction = false), editing = true)).isEqualTo(WebAction.TogglePick)
    }

    @Test
    fun `Esc is handed to the state whenever anything is active and to the page otherwise`() {
        listOf(
            HotKeyModes(regionSelecting = true), HotKeyModes(menuOpen = true), HotKeyModes(picking = true), HotKeyModes(annotating = true),
            HotKeyModes(interaction = false, picking = true), HotKeyModes(picking = true, annotating = true),
        ).forEach { assertThat(resolve(KeyEvent.VK_ESCAPE, modes = it)).describedAs(it.toString()).isEqualTo(WebAction.EscapeAnnotation) }
        assertThat(resolve(KeyEvent.VK_ESCAPE)).isNull()
        assertThat(resolve(KeyEvent.VK_ESCAPE, shift, HotKeyModes(picking = true))).isNull()
    }

    @Test
    fun `Enter comments the selection only when it is ready and no Shift or Ctrl is held`() {
        val ready = HotKeyModes(commentReady = true)
        assertThat(resolve(KeyEvent.VK_ENTER, modes = ready)).isEqualTo(WebAction.CommentSelection)
        assertThat(resolve(KeyEvent.VK_ENTER)).isNull()
        assertThat(resolve(KeyEvent.VK_ENTER, shift, ready)).isNull()
        assertThat(resolve(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK, ready)).isNull()
        assertThat(resolve(KeyEvent.VK_ENTER, modes = ready, editing = true)).describedAs("a page text input keeps its Enter").isNull()
        assertThat(resolve(KeyEvent.VK_ENTER, modes = ready.copy(interaction = false), editing = true)).isEqualTo(WebAction.CommentSelection)
    }

    @Test
    fun `the typed and released echo of a consumed key is swallowed and others are not`() {
        val guard = HotKeyGuard()
        val pressed = guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_I, none, idle, false)
        assertThat(pressed).isEqualTo(HotKeyOutcome(WebAction.TogglePick, true))
        assertThat(guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_I, none, idle, false)).isEqualTo(HotKeyOutcome(null, true))
        assertThat(guard.onKey(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, none, idle, false).swallow).isTrue()
        assertThat(guard.onKey(KeyEvent.KEY_RELEASED, KeyEvent.VK_I, none, idle, false).swallow).isTrue()
        assertThat(guard.onKey(KeyEvent.KEY_RELEASED, KeyEvent.VK_I, none, idle, false).swallow).isFalse()

        assertThat(guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_X, none, idle, false)).isEqualTo(HotKeyOutcome(null, false))
        assertThat(guard.onKey(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, none, idle, false).swallow).isFalse()
        assertThat(guard.onKey(KeyEvent.KEY_RELEASED, KeyEvent.VK_X, none, idle, false).swallow).isFalse()
    }

    @Test
    fun `an unconsumed Esc and a typed key in a text field reach the page`() {
        val guard = HotKeyGuard()
        assertThat(guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_ESCAPE, none, idle, false)).isEqualTo(HotKeyOutcome(null, false))
        assertThat(guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_I, none, idle, true)).isEqualTo(HotKeyOutcome(null, false))
        assertThat(guard.onKey(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, none, idle, true).swallow).isFalse()
    }

    @Test
    fun `tool keys select their tool, only plain and not while editing`() {
        val keys = mapOf(
            KeyEvent.VK_V to WebTool.POINTER, KeyEvent.VK_M to WebTool.SELECT, KeyEvent.VK_P to WebTool.PEN,
            KeyEvent.VK_B to WebTool.RECT, KeyEvent.VK_E to WebTool.ELLIPSE, KeyEvent.VK_A to WebTool.ARROW,
            KeyEvent.VK_C to WebTool.RING,
        )
        keys.forEach { (key, tool) ->
            assertThat(resolve(key)).isEqualTo(WebAction.SelectTool(tool))
            assertThat(resolve(key, shift)).isNull()
            assertThat(resolve(key, InputEvent.CTRL_DOWN_MASK)).isNull()
            assertThat(resolve(key, editing = true)).isNull()
        }
    }

    @Test
    fun `every tool hotkey matches the key in WebTool`() {
        WebTool.entries.forEach {
            assertThat(resolve(KeyEvent.getExtendedKeyCodeForChar(it.key.code))).isEqualTo(WebAction.SelectTool(it))
        }
    }

    @Test
    fun `escapeStep picks the first applicable step in order`() {
        val all = EscapeState(true, true, true, true, true, WebTool.PEN)
        assertThat(escapeStep(all)).isEqualTo(EscapeStep.REGION)
        assertThat(escapeStep(all.copy(regionActive = false))).isEqualTo(EscapeStep.POPOVER)
        assertThat(escapeStep(all.copy(regionActive = false, popoverOpen = false))).isEqualTo(EscapeStep.GESTURE)
        assertThat(escapeStep(EscapeState(pickActive = true, selectionNonEmpty = true, tool = WebTool.PEN))).isEqualTo(EscapeStep.PICK)
        assertThat(escapeStep(EscapeState(selectionNonEmpty = true, tool = WebTool.PEN))).isEqualTo(EscapeStep.SELECTION)
        assertThat(escapeStep(EscapeState(tool = WebTool.PEN))).isEqualTo(EscapeStep.TOOL_TO_POINTER)
        assertThat(escapeStep(EscapeState())).isEqualTo(EscapeStep.PASS_TO_PAGE)
    }

    @Test
    fun `a typed event with no consumed press right before it is not swallowed`() {
        val guard = HotKeyGuard()
        guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_I, none, idle, false)
        guard.onKey(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, none, idle, false)
        assertThat(guard.onKey(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, none, idle, false).swallow).isFalse()

        guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_Q, none, idle, false)
        guard.onKey(KeyEvent.KEY_RELEASED, KeyEvent.VK_Q, none, idle, false)
        assertThat(guard.onKey(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, none, idle, false).swallow).isFalse()
    }

    @Test
    fun `F5 reloads and Ctrl+F5 or Shift+F5 reload without the cache, also while the page edits text`() {
        assertThat(resolve(KeyEvent.VK_F5)).isEqualTo(WebAction.Reload)
        assertThat(resolve(KeyEvent.VK_F5, editing = true)).isEqualTo(WebAction.Reload)
        assertThat(resolve(KeyEvent.VK_F5, InputEvent.CTRL_DOWN_MASK)).isEqualTo(WebAction.HardReload)
        assertThat(resolve(KeyEvent.VK_F5, shift)).isEqualTo(WebAction.HardReload)
        assertThat(resolve(KeyEvent.VK_F5, InputEvent.ALT_DOWN_MASK)).isNull()
        val guard = HotKeyGuard()
        assertThat(guard.onKey(KeyEvent.KEY_PRESSED, KeyEvent.VK_F5, none, idle, false)).isEqualTo(HotKeyOutcome(WebAction.Reload, true))
    }

    @Test
    fun `Delete and Backspace remove selected marks in every tool state, but not with Shift or without a selection`() {
        val selected = HotKeyModes(marksSelected = true, annotating = true)
        listOf(KeyEvent.VK_DELETE, KeyEvent.VK_BACK_SPACE).forEach { key ->
            assertThat(resolve(key, modes = selected)).isEqualTo(WebAction.DeleteMarks)
            assertThat(resolve(key, modes = selected.copy(annotating = false, commentReady = true))).isEqualTo(WebAction.DeleteMarks)
            assertThat(resolve(key, shift, selected)).isNull()
            assertThat(resolve(key, modes = idle)).isNull()
            assertThat(resolve(key, modes = selected, editing = true)).describedAs("a page text input keeps its Backspace").isNull()
            assertThat(HotKeyGuard().onKey(KeyEvent.KEY_PRESSED, key, none, selected, false)).isEqualTo(HotKeyOutcome(WebAction.DeleteMarks, true))
        }
    }
}
