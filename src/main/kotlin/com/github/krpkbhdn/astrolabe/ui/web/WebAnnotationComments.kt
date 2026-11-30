package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.clearText
import com.github.krpkbhdn.astrolabe.ui.state.runGuarded
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** The ordered write chain of one browser: comment writes and mark placements reach the store in call order, one at a time. */
internal class WebAnnotationComments(
    private val service: WebReviewService,
    private val scope: CoroutineScope,
    private val ioContext: CoroutineContext,
    private val reportError: (String) -> Unit,
) {
    /** Runs [block] after every earlier chain entry, so a mark merging two drawings always sees the comment typed before it. */
    fun chain(view: WebView, block: suspend () -> Unit) {
        val a = view.annotations
        val previous = a.commentWrites
        a.commentWrites = scope.launch {
            previous?.join()
            block()
        }
    }

    /** Waits for everything chained so far. */
    suspend fun drain(view: WebView) {
        view.annotations.commentWrites?.join()
    }

    /** [onFailed] runs when the write throws, so the next trigger tries again. */
    fun queue(view: WebView, comment: PendingComment, onFailed: () -> Unit = {}) = chain(view) {
        runGuarded(reportError) {
            view.annotations.placeLock.withLock {
                try {
                    write(view, comment)
                } catch (e: Exception) {
                    onFailed()
                    throw e
                }
            }
        }
    }

    /** False when the item was deleted meanwhile: that write is skipped without a word. */
    private suspend fun write(view: WebView, comment: PendingComment): Boolean {
        if (comment.itemId in view.annotations.deletedMarks) return false
        val item = ioContext.io { service.updateComment(comment.itemId, comment.text) }
        view.pageItems = view.pageItems.map { if (it.id() == item.id()) item else it }
        return true
    }

    /** With the place lock held: closes the chip of an item (hint or input) and writes its pending text now. */
    suspend fun commitChipInline(view: WebView) {
        val a = view.annotations
        val state = a.chip
        if (state == ChipState.Hidden || (state is ChipState.Input && state.itemId == null)) return
        val pending = CommentCommit.pending(state, a.commentText.text.toString(), a.chipSaved)
        a.chip = ChipState.Hidden
        a.commentText.clearText()
        pending?.let { write(view, it) }
    }
}
