package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.WebShape
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebAnnotationStateTest {
    private val element = ElementTarget("a", "/a", "a", "", emptyList(), "", "", null, null, emptyMap(), null, null, null, null)

    private fun selected(state: AnnotationState) {
        state.selection = SelectionInfo(listOf(element), 1, Rect(1.0, 2.0, 3.0, 4.0))
    }

    @Test
    fun escapeStateReflectsWhatTheCanvasHolds() {
        val state = AnnotationState()
        assertThat(escapeStep(state.escapeState(false, false, false))).isEqualTo(EscapeStep.PASS_TO_PAGE)
        state.tool = WebTool.PEN
        assertThat(escapeStep(state.escapeState(false, false, false))).isEqualTo(EscapeStep.TOOL_TO_POINTER)
        selected(state)
        assertThat(escapeStep(state.escapeState(false, false, false))).isEqualTo(EscapeStep.SELECTION)
        assertThat(escapeStep(state.escapeState(false, false, true))).isEqualTo(EscapeStep.PICK)
        state.gesture = GestureDraft(WebTool.PEN, GesturePoint(0f, 0f))
        assertThat(escapeStep(state.escapeState(false, false, true))).isEqualTo(EscapeStep.GESTURE)
        state.chip = ChipState.Input(5L)
        assertThat(escapeStep(state.escapeState(false, false, false))).isEqualTo(EscapeStep.POPOVER)
        assertThat(escapeStep(state.escapeState(true, true, true))).isEqualTo(EscapeStep.REGION)
    }

    @Test
    fun commentIsReadyOnlyForASelectionUnderTheSelectTool() {
        val state = AnnotationState()
        selected(state)
        assertThat(state.commentReady).isFalse()
        state.tool = WebTool.SELECT
        assertThat(state.commentReady).isTrue()
        assertThat(state.selectionCount).isEqualTo(1)
        state.selection = SelectionInfo.NONE
        assertThat(state.commentReady).isFalse()
    }

    @Test
    fun resetDropsEverythingBoundToThePageButKeepsTheTool() {
        val state = AnnotationState()
        state.tool = WebTool.RECT
        selected(state)
        state.gesture = GestureDraft(WebTool.RECT, GesturePoint(0f, 0f))
        state.reset()
        assertThat(state.selection.isEmpty).isTrue()
        assertThat(state.gesture).isNull()
        assertThat(state.tool).isEqualTo(WebTool.RECT)
        state.tool = WebTool.POINTER
        state.drawing = PendingDrawing().requested("d1", AnchorRequest(WebShape.Type.RING, listOf(GesturePoint(1f, 1f)), 3.0))
        assertThat(state.active).describedAs("a mark still waiting for the page owns no Esc").isFalse()
        state.reset()
        assertThat(state.drawing.isEmpty).isTrue()
    }

    @Test
    fun selectModeIsToggleOnlyWithCtrl() {
        assertThat(selectMode(true)).isEqualTo("toggle")
        assertThat(selectMode(false)).isEqualTo("replace")
    }
}
