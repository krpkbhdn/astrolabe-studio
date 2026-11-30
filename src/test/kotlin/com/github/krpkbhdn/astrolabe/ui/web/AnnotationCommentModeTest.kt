package com.github.krpkbhdn.astrolabe.ui.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AnnotationCommentModeTest {
    @Test
    fun printableCharacterExpandsAndIsInserted() {
        assertThat(AnnotationCommentMode.onKeyDown('a'.code, false, false)).isEqualTo(CompactKey.EXPAND_AND_INSERT)
    }

    @Test
    fun spaceOnlyExpands() {
        assertThat(AnnotationCommentMode.onKeyDown(' '.code, true, false)).isEqualTo(CompactKey.EXPAND)
    }

    @Test
    fun chordsAndControlKeysAreIgnored() {
        assertThat(AnnotationCommentMode.onKeyDown('c'.code, false, true)).isEqualTo(CompactKey.IGNORE)
        assertThat(AnnotationCommentMode.onKeyDown(0, false, false)).isEqualTo(CompactKey.IGNORE)
        assertThat(AnnotationCommentMode.onKeyDown('\n'.code, false, false)).isEqualTo(CompactKey.IGNORE)
    }

    @Test
    fun deleteAndBackspaceOnTheCompactHintRemoveTheMarkButChordsDoNot() {
        assertThat(AnnotationCommentMode.onKeyDown(127, false, false, isDelete = true)).isEqualTo(CompactKey.DELETE_MARKS)
        assertThat(AnnotationCommentMode.onKeyDown(8, false, false, isDelete = true)).isEqualTo(CompactKey.DELETE_MARKS)
        assertThat(AnnotationCommentMode.onKeyDown(127, false, true, isDelete = true)).isEqualTo(CompactKey.IGNORE)
        assertThat(AnnotationCommentMode.onKeyDown(8, false, false)).describedAs("not a delete without the flag").isEqualTo(CompactKey.IGNORE)
    }

    @Test
    fun hintMentionsDictationOnlyWhenUsable() {
        assertThat(AnnotationCommentMode.hint(false)).isEqualTo("Type to add a comment")
        assertThat(AnnotationCommentMode.hint(true)).isEqualTo("Type to add a comment · hold Space to dictate")
    }

    @Test
    fun theExistingHintAsksForQAndNamesAddOrEdit() {
        assertThat(AnnotationCommentMode.existingHint(true)).isEqualTo("Press Q to edit comment")
        assertThat(AnnotationCommentMode.existingHint(false)).isEqualTo("Press Q to add a comment")
    }
}
