package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.github.krpkbhdn.astrolabe.ui.components.AppButton
import com.github.krpkbhdn.astrolabe.ui.components.ButtonVariant
import com.github.krpkbhdn.astrolabe.ui.components.Label
import com.github.krpkbhdn.astrolabe.ui.components.card
import com.github.krpkbhdn.astrolabe.ui.theme.Radius
import com.github.krpkbhdn.astrolabe.ui.theme.Spacing
import com.github.krpkbhdn.astrolabe.ui.theme.Type
import com.github.krpkbhdn.astrolabe.ui.theme.colors
import com.github.krpkbhdn.astrolabe.ui.voice.VoiceTextArea

private val popoverWidth = 320.dp
private val popoverHeight = 190.dp

/** Comment box floating at the right-click spot for a "Leave feedback" draft: Ctrl+Enter saves, Esc cancels. */
@Composable
fun WebFeedbackPopover(view: WebView, state: WebState) {
    val menu = view.contextMenu?.takeIf { it.feedback } ?: return
    val target = view.picked
    LaunchedEffect(target) { if (target == null) view.contextMenu = null }
    if (target == null) return
    val density = LocalDensity.current
    val cancel = { state.cancelDraft(view); WebContextActions.dismiss(view) }
    val save = { if (view.canSave) { state.saveDraft(view); WebContextActions.dismiss(view) } }
    FeedbackBox(
        with(density) { DpOffset(menu.canvasOffset.x.toDp(), menu.canvasOffset.y.toDp()) }, target.selector, true, view.comment,
        if (view.editingItem != null) "Save" else "Add to review", view.canSave && !view.draftSaving, listOf(view.draftGeneration, view.keepEditingTick), cancel, save,
    )
}

@Composable
private fun FeedbackBox(
    at: DpOffset,
    title: String,
    mono: Boolean,
    comment: TextFieldState,
    confirm: String,
    canSave: Boolean,
    focusKeys: List<Any>,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val x = at.x.coerceIn(0.dp, (maxWidth - popoverWidth).coerceAtLeast(0.dp))
        val y = at.y.coerceIn(0.dp, (maxHeight - popoverHeight).coerceAtLeast(0.dp))
        FeedbackCard(title, mono, comment, confirm, canSave, focusKeys, onCancel, onSave, Modifier.offset(x, y))
    }
}

/** The comment card itself, placed by the caller: the right-click draft and the page selection share it. */
@Composable
internal fun FeedbackCard(
    title: String,
    mono: Boolean,
    comment: TextFieldState,
    confirm: String,
    canSave: Boolean,
    focusKeys: List<Any>,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val save = { if (canSave) onSave() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusKeys) { focus.requestFocus() }
    Column(
        modifier.width(popoverWidth).card(RoundedCornerShape(Radius.md), colors.surfaceRaised).padding(Spacing.md)
            .onKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { onCancel(); true } else false },
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Label(title, Modifier.fillMaxWidth(), color = colors.textTertiary, style = if (mono) Type.monoSmall else Type.caption, tooltipWhenTruncated = true)
        VoiceTextArea(comment, Modifier.fillMaxWidth(), placeholder = "What should change here?", focusRequester = focus, minLines = 2, maxLines = 5, onSubmit = save)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End)) {
            AppButton("Cancel", onCancel, variant = ButtonVariant.GHOST, compact = true)
            AppButton(confirm, save, variant = ButtonVariant.PRIMARY, enabled = canSave, compact = true)
        }
    }
}
