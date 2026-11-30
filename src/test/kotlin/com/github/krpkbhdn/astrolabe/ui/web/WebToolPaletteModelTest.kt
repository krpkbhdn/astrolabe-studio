package com.github.krpkbhdn.astrolabe.ui.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebToolPaletteModelTest {
    @Test
    fun groupsCoverEveryToolOnceInOrder() {
        assertThat(WebToolPaletteModel.toolGroups.flatten()).containsExactlyElementsOf(WebTool.entries)
    }

    @Test
    fun blankPageDisablesAnnotationToolsButNotPointer() {
        assertThat(WebToolPaletteModel.toolEnabled(WebTool.PEN, pageReady = false, locked = false)).isFalse()
        assertThat(WebToolPaletteModel.toolEnabled(WebTool.POINTER, pageReady = false, locked = false)).isTrue()
    }

    @Test
    fun lockedPageDisablesPointerOnly() {
        assertThat(WebToolPaletteModel.toolEnabled(WebTool.POINTER, pageReady = true, locked = true)).isFalse()
        assertThat(WebToolPaletteModel.toolEnabled(WebTool.RECT, pageReady = true, locked = true)).isTrue()
    }

    @Test
    fun aPageIsReadyOnceItHasARealAddress() {
        assertThat(WebToolPaletteModel.pageReady("")).isFalse()
        assertThat(WebToolPaletteModel.pageReady("about:blank")).isFalse()
        assertThat(WebToolPaletteModel.pageReady("http://localhost:4200/")).isTrue()
    }

    @Test
    fun attachTooltipNamesTheState() {
        assertThat(WebToolPaletteModel.attachTooltip(true)).startsWith("Attach screenshots: on")
        assertThat(WebToolPaletteModel.attachTooltip(false)).startsWith("Attach screenshots: off")
    }

    @Test
    fun tooltipNamesTheTool() {
        assertThat(WebToolPaletteModel.tooltip(WebTool.PEN)).startsWith("Pen")
    }
}
