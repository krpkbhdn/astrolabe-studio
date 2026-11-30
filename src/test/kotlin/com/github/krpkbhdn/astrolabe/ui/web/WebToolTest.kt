package com.github.krpkbhdn.astrolabe.ui.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebToolTest {
    @Test
    fun `drag tools are select pen rect ellipse and arrow`() {
        assertThat(WebTool.entries.filter { it.isDrag })
            .containsExactly(WebTool.SELECT, WebTool.PEN, WebTool.RECT, WebTool.ELLIPSE, WebTool.ARROW)
    }

    @Test
    fun `hotkeys and labels are unique and filled`() {
        assertThat(WebTool.entries.map { it.key }).doesNotHaveDuplicates()
        assertThat(WebTool.entries.map { it.label }).doesNotHaveDuplicates().allMatch { it.isNotBlank() }
        assertThat(WebTool.entries).allMatch { it.hint.isNotBlank() }
    }
}
