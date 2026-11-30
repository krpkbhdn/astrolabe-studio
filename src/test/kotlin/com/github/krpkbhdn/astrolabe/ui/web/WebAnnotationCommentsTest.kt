@file:OptIn(ExperimentalCoroutinesApi::class)

package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** The ordered write chain: comment writes and placements run one after the other, in call order. */
class WebAnnotationCommentsTest {
    private val fx = AnnotationFixture()
    private val view = fx.view
    private val comments = WebAnnotationComments(fx.service, fx.scope, fx.ioContext) { fx.errors += it }

    @Test
    fun `chained work runs in call order even when an earlier entry waits`() {
        val gate = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        comments.chain(view) { gate.await(); order += "first" }
        comments.chain(view) { order += "second" }
        fx.step()
        assertThat(order).isEmpty()
        gate.complete(Unit)
        fx.step()
        assertThat(order).containsExactly("first", "second")
    }

    @Test
    fun `drain waits for everything chained so far`() {
        val gate = CompletableDeferred<Unit>()
        comments.chain(view) { gate.await() }
        val drained = fx.scope.launch { comments.drain(view) }
        fx.step()
        assertThat(drained.isCompleted).isFalse()
        gate.complete(Unit)
        fx.step()
        assertThat(drained.isCompleted).isTrue()
    }

    @Test
    fun `a write for a deleted item is skipped without a word`() {
        view.annotations.deletedMarks += 8L
        comments.queue(view, PendingComment(8, "text"))
        fx.step()
        verify(fx.service, never()).updateComment(anyLong(), anyString())
        assertThat(fx.errors).isEmpty()
    }

    @Test
    fun `a failing write is reported once, tells its caller and does not stop the next write`() {
        `when`(fx.service.updateComment(1, "bad")).thenThrow(IllegalStateException("Only an open item can be edited"))
        `when`(fx.service.updateComment(2, "good")).thenReturn(fx.item(2, "good"))
        var failed = 0
        comments.queue(view, PendingComment(1, "bad")) { failed++ }
        comments.queue(view, PendingComment(2, "good"))
        fx.step()
        assertThat(fx.errors).containsExactly("Only an open item can be edited")
        assertThat(failed).isEqualTo(1)
        verify(fx.service).updateComment(2, "good")
    }

    @Test
    fun `a written comment replaces the item in the page's list`() {
        view.pageItems = listOf(fx.item(3, "old"))
        `when`(fx.service.updateComment(3, "new")).thenReturn(fx.item(3, "new"))
        comments.queue(view, PendingComment(3, "new"))
        fx.step()
        assertThat(view.pageItems.single().comment()).isEqualTo("new")
    }

    @Test
    fun `an inline commit writes the pending text and closes the chip`() {
        fx.open(5, "", "typed")
        fx.scope.launch { comments.commitChipInline(view) }
        fx.step()
        assertThat(fx.writtenComments()).containsExactly("typed")
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        assertThat(view.annotations.commentText.text.toString()).isEmpty()
    }

    @Test
    fun `an inline commit leaves a selection input alone`() {
        view.annotations.chip = ChipState.Input(null)
        view.annotations.commentText.setTextAndPlaceCursorAtEnd("selection text")
        fx.scope.launch { comments.commitChipInline(view) }
        fx.step()
        assertThat(view.annotations.chip).isEqualTo(ChipState.Input(null))
        assertThat(view.annotations.commentText.text.toString()).isEqualTo("selection text")
        verify(fx.service, never()).updateComment(anyLong(), anyString())
    }
}
