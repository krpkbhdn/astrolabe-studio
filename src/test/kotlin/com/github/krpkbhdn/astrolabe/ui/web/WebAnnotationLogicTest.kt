package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.ElementAnchor
import com.github.krpkbhdn.astrolabe.web.WebShape
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebAnnotationLogicTest {
    private companion object { const val CAP = 20 }

    private fun shape(tag: String, doc: List<WebShape.Point> = emptyList(), type: WebShape.Type = WebShape.Type.RECT) =
        WebShape(type, ElementAnchor(tag, "/$tag", tag, null, null, "", "", "", emptyMap()), emptyList(), doc, 3.0, emptyList())

    private fun item(id: Long, shapes: Int, comment: String = "") = MergeCandidate(id, List(shapes) { shape("s$id-$it") }, comment)

    @Test
    fun aSmallStrokeInABigElementGetsItsOwnBoundsAsTheChipTarget() {
        val box = MarkBounds.of(WebShape.Type.FREEHAND, listOf(GesturePoint(60f, 340f), GesturePoint(75f, 355f), GesturePoint(90f, 345f)), 3.0)!!
        // 30 wide, 15 high stroke plus half the width, one pixel and the 4 px margin on every side
        assertThat(box).isEqualTo(Rect(60.0 - 6.5, 340.0 - 6.5, 30.0 + 13.0, 15.0 + 13.0))
        assertThat(MarkBounds.of(WebShape.Type.RING, listOf(GesturePoint(50f, 60f)), 3.0)).describedAs("a ring starts as a small box around its click").isEqualTo(Rect(36.0, 46.0, 28.0, 28.0))
        assertThat(MarkBounds.of(WebShape.Type.RECT, emptyList(), 3.0)).isNull()
    }

    @Test
    fun aMarkCrossingNothingIsANewItem() {
        assertThat(MarkMerge.decide(shape("n"), emptyList(), listOf(item(1, 1)), CAP)).isEqualTo(MarkPlacement.NewItem)
        assertThat(MarkMerge.decide(shape("n"), listOf(9L), listOf(item(1, 1)), CAP)).isEqualTo(MarkPlacement.NewItem)
    }

    @Test
    fun aMarkJoinsTheLowestIdItemItCrossesAndAbsorbsTheOthers() {
        val new = shape("n")
        val plan = MarkMerge.decide(new, listOf(5L, 2L, 5L), listOf(item(2, 1, "a"), item(5, 2, ""), item(7, 1)), CAP) as MarkPlacement.Merge
        assertThat(plan.targetId).isEqualTo(2)
        assertThat(plan.absorbed).containsExactly(5L)
        assertThat(plan.shapes).hasSize(4).endsWith(new)
        assertThat(plan.comment).describedAs("the target keeps its own text").isEqualTo("a")
    }

    @Test
    fun absorbedCommentsAreKeptAndAMergeWithoutThemLeavesTheTargetsOwn() {
        val joined = MarkMerge.decide(shape("n"), listOf(1L, 2L), listOf(item(1, 1, "first"), item(2, 1, "second")), CAP) as MarkPlacement.Merge
        assertThat(joined.comment).isEqualTo("first\nsecond")
        val plain = MarkMerge.decide(shape("n"), listOf(1L), listOf(item(1, 1, "first")), CAP) as MarkPlacement.Merge
        assertThat(plain.comment).isEqualTo("first")
    }

    @Test
    fun aUnionAboveTheShapeCapStartsANewItem() {
        assertThat(MarkMerge.decide(shape("n"), listOf(1L), listOf(item(1, CAP)), CAP)).isEqualTo(MarkPlacement.NewItem)
        assertThat(MarkMerge.decide(shape("n"), listOf(1L), listOf(item(1, CAP - 1)), CAP)).isInstanceOf(MarkPlacement.Merge::class.java)
    }

    @Test
    fun theChipShowsTheHintThenExpandsOnTypingAndLivesWhileItsMarkIsSelected() {
        val hint = ChipLifecycle.marked(4)
        assertThat(ChipLifecycle.selectionCleared(hint)).describedAs("no timer: only the selection ending ends the hint").isEqualTo(ChipState.Hidden)
        assertThat(ChipLifecycle.typed(hint)).isEqualTo(ChipState.Input(4))
        assertThat(ChipLifecycle.selectionCleared(ChipState.Input(4))).describedAs("a text being typed stays").isEqualTo(ChipState.Input(4))
        assertThat(ChipLifecycle.typed(ChipState.Hidden)).isEqualTo(ChipState.Hidden)
        assertThat(ChipLifecycle.ended()).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun aChangedItemIsTakenOnceAndThenNothingIsPending() {
        val t = ShotTracker()
        t.mark(1)
        t.mark(2)
        t.mark(1)
        assertThat(t.take()).containsExactly(1L, 2L)
        assertThat(t.take()).isEmpty()
    }

    @Test
    fun aDeletedOrMergedItemLeavesNoShotBehind() {
        val t = ShotTracker()
        t.mark(1)
        t.mark(2)
        t.cancel(1)
        assertThat(t.take()).containsExactly(2L)
    }

    @Test
    fun backgroundShotsNeverMakeANoticeOnlyASendWithMissingShotsDoes() {
        assertThat(ShotOutcome.sendNotice(listOf(ShotOutcome.SAVED, ShotOutcome.SAVED))).isNull()
        assertThat(ShotOutcome.sendNotice(emptyList())).isNull()
        assertThat(ShotOutcome.sendNotice(listOf(ShotOutcome.SAVED, ShotOutcome.SKIPPED))).describedAs("a scrolled-out live mark is missing too").isEqualTo(ShotOutcome.MISSING_NOTICE)
        assertThat(ShotOutcome.sendNotice(listOf(ShotOutcome.SAVED, ShotOutcome.BUSY, ShotOutcome.FAILED))).isEqualTo(ShotOutcome.MISSING_NOTICE)
    }

    @Test
    fun anInputBoundToAnItemCommitsOnlyAChangedText() {
        assertThat(CommentCommit.pending(ChipState.Input(4), "new", "old")).isEqualTo(PendingComment(4, "new"))
        assertThat(CommentCommit.pending(ChipState.Input(4), "same", "same")).isNull()
        assertThat(CommentCommit.pending(ChipState.Input(null), "text", "")).isNull()
        assertThat(CommentCommit.pending(ChipLifecycle.marked(4), "text", "")).isNull()
        assertThat(CommentCommit.pending(ChipState.Hidden, "text", "")).isNull()
    }

    @Test
    fun anEmptiedCommentIsCommittedToo() {
        assertThat(CommentCommit.pending(ChipState.Input(4), "", "old")).isEqualTo(PendingComment(4, ""))
    }

    @Test
    fun escapeRestoresTheBaselineOnlyAfterAnAutosaveReplacedIt() {
        assertThat(CommentCommit.revert(ChipState.Input(4), "base", "base")).isNull()
        assertThat(CommentCommit.revert(ChipState.Input(4), "base", "typed")).isEqualTo(PendingComment(4, "base"))
        assertThat(CommentCommit.revert(ChipState.Input(null), "base", "typed")).isNull()
        assertThat(CommentCommit.revert(ChipState.Hidden, "base", "typed")).isNull()
    }

    @Test
    fun plainClickReplacesTheSelectionAndCtrlTogglesIt() {
        assertThat(MarkSelection.click(setOf(1L, 2L), 3, false)).containsExactly(3L)
        assertThat(MarkSelection.click(setOf(1L), 2, true)).containsExactlyInAnyOrder(1L, 2L)
        assertThat(MarkSelection.click(setOf(1L, 2L), 2, true)).containsExactly(1L)
    }

    @Test
    fun deleteNeedsSelectedMarksAndNoTextInput() {
        assertThat(MarkSelection.deletesOnKey(KeyEvent.VK_DELETE, false, true, false)).isTrue()
        assertThat(MarkSelection.deletesOnKey(KeyEvent.VK_BACK_SPACE, false, true, false)).isTrue()
        assertThat(MarkSelection.deletesOnKey(KeyEvent.VK_DELETE, false, false, false)).isFalse()
        assertThat(MarkSelection.deletesOnKey(KeyEvent.VK_DELETE, false, true, true)).isFalse()
        assertThat(MarkSelection.deletesOnKey(KeyEvent.VK_DELETE, true, true, false)).isFalse()
        assertThat(MarkSelection.deletesOnKey(KeyEvent.VK_A, false, true, false)).isFalse()
    }

    @Test
    fun deleteKeyResolvesOnlyWhenMarksAreSelectedAndThePageIsNotEditing() {
        val marks = HotKeyModes(marksSelected = true)
        assertThat(WebHotKeys.resolve(KeyEvent.VK_DELETE, 0, marks, false)).isEqualTo(WebAction.DeleteMarks)
        assertThat(WebHotKeys.resolve(KeyEvent.VK_BACK_SPACE, 0, marks, false)).isEqualTo(WebAction.DeleteMarks)
        assertThat(WebHotKeys.resolve(KeyEvent.VK_DELETE, 0, HotKeyModes(), false)).isNull()
        assertThat(WebHotKeys.resolve(KeyEvent.VK_DELETE, InputEvent.CTRL_DOWN_MASK, marks, false)).isNull()
        assertThat(WebHotKeys.resolve(KeyEvent.VK_DELETE, 0, marks, true)).isNull()
    }

    @Test
    fun savedMarksAreDrawnFromDocumentPointsMinusScrollAndRingsAreOutlined() {
        val box = CssRect(10.0, 20.0, 30.0, 40.0)
        val line = shape("a", listOf(WebShape.Point(100.0, 500.0), WebShape.Point(150.0, 520.0)), WebShape.Type.ARROW)
        val ring = shape("r", type = WebShape.Type.RING)
        val drawn = AnnotatedCapture.drawnMarks(listOf(line, ring), 0.0, 400.0, box)
        assertThat(drawn).hasSize(2)
        assertThat(drawn[0].points()).containsExactly(WebShape.Point(100.0, 100.0), WebShape.Point(150.0, 120.0))
        assertThat(drawn[1].type()).isNull()
    }

    @Test
    fun deleteTableOverSelectionTextFocusAndKey() {
        listOf(KeyEvent.VK_DELETE, KeyEvent.VK_BACK_SPACE).forEach { key ->
            for (selected in listOf(true, false)) for (text in listOf(true, false)) {
                assertThat(MarkSelection.deletesOnKey(key, false, selected, text)).describedAs("key=$key selected=$selected text=$text").isEqualTo(selected && !text)
            }
        }
        // every tool resolves Delete the same: the hotkey layer has no tool dependence, only the marks and the page-editing state
        val modes = HotKeyModes(marksSelected = true, annotating = true)
        assertThat(WebHotKeys.resolve(KeyEvent.VK_DELETE, 0, modes, false)).isEqualTo(WebAction.DeleteMarks)
        assertThat(WebHotKeys.resolve(KeyEvent.VK_DELETE, 0, modes.copy(interaction = false), true)).isEqualTo(WebAction.DeleteMarks)
    }

    @Test
    fun anExistingHintNeverTurnsIntoAnInputByTyping() {
        val existing = ChipLifecycle.marked(4, fresh = false)
        assertThat(ChipLifecycle.typed(existing)).isEqualTo(existing)
        assertThat(ChipLifecycle.typed(ChipLifecycle.marked(4))).isEqualTo(ChipState.Input(4))
        assertThat(CommentCommit.pending(ChipState.Card(5), "new", "old")).isEqualTo(PendingComment(5, "new"))
        assertThat(CommentCommit.pending(ChipState.Card(5), "old", "old")).isNull()
    }

    @Test
    fun qRoutesToTheSelectionCardFirstThenTheSelectedExistingItemElseTheElementUnderThePointer() {
        val kinds = WebItemKind.entries
        assertThat(QuickRoute.of(true, WebItemKind.DRAWING, false)).isEqualTo(QuickRoute.SELECTION_CARD)
        assertThat(QuickRoute.of(false, WebItemKind.DRAWING, false)).isEqualTo(QuickRoute.MARK_COMMENT)
        assertThat(QuickRoute.of(false, WebItemKind.SELECTION, false)).isEqualTo(QuickRoute.SELECTION_ITEM)
        assertThat(QuickRoute.of(false, WebItemKind.ELEMENT, false)).isEqualTo(QuickRoute.ELEMENT_ITEM)
        assertThat(QuickRoute.of(false, null, false)).isEqualTo(QuickRoute.ELEMENT_UNDER_POINTER)
        kinds.forEach { assertThat(QuickRoute.of(false, it, true)).describedAs("a fresh hint keeps the old Q").isEqualTo(QuickRoute.ELEMENT_UNDER_POINTER) }
    }
}
