package com.github.krpkbhdn.astrolabe.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.github.krpkbhdn.astrolabe.ui.components.AppTextArea
import com.github.krpkbhdn.astrolabe.ui.components.DEFAULT_MAX_LINES
import com.github.krpkbhdn.astrolabe.ui.components.DEFAULT_MIN_LINES
import com.github.krpkbhdn.astrolabe.ui.theme.Spacing
import java.util.concurrent.TimeUnit

/** Voice settings set once at the window root; null (previews, tests) turns dictation off everywhere. */
val LocalVoice = staticCompositionLocalOf<VoiceSettingsState?> { null }

/** [AppTextArea] with hold-Space dictation and its status row, when voice is configured. Only the focused field gets key events, so several fields in one dialog do not clash. */
@Composable
fun VoiceTextArea(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    focusRequester: FocusRequester? = null,
    minLines: Int = DEFAULT_MIN_LINES,
    maxLines: Int = DEFAULT_MAX_LINES,
    onSubmit: () -> Unit = {},
    holdStartedAtNanos: Long? = null,
    spaceStillDown: () -> Boolean = { true },
) {
    val voice = LocalVoice.current
    val dictation = rememberVoiceDictation(state, voice)
    var focused by remember { mutableStateOf(false) }
    // a Space held down before this field existed (compact comment box) keeps counting from its original key-down, once this field can see its key-up
    LaunchedEffect(dictation, focused) {
        if (focused && holdStartedAtNanos != null) dictation?.holdStarted(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - holdStartedAtNanos), spaceStillDown())
    }
    DictationArea(state, dictation, voice?.dictationUsable == true, modifier.onFocusChanged { focused = it.hasFocus }, placeholder, focusRequester, minLines, maxLines, onSubmit)
}

@Composable
internal fun DictationArea(
    state: TextFieldState,
    dictation: VoiceDictation?,
    usable: Boolean,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    focusRequester: FocusRequester? = null,
    minLines: Int = DEFAULT_MIN_LINES,
    maxLines: Int = DEFAULT_MAX_LINES,
    onSubmit: () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        AppTextArea(state, modifier, placeholder, focusRequester, minLines = minLines, maxLines = maxLines, onSubmit = onSubmit, voice = dictation)
        if (dictation != null && (usable || dictation.status != DictationStatus.Idle)) DictationStatusRow(dictation.status)
    }
}
