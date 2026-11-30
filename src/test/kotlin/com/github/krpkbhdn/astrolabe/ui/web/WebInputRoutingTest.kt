package com.github.krpkbhdn.astrolabe.ui.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebInputRoutingTest {
    @Test
    fun aFreshlyOpenedPageTakesTheMouseAtOnce() {
        assertThat(InputRouting.route(WebTool.POINTER, interaction = true, shooting = false)).isEqualTo(PointerRoute.PAGE)
    }

    @Test
    fun onlyAUserCaptureSwallowsInput() {
        assertThat(InputRouting.route(WebTool.POINTER, interaction = true, shooting = true)).isEqualTo(PointerRoute.BLOCKED)
        assertThat(InputRouting.route(WebTool.PEN, interaction = false, shooting = true)).isEqualTo(PointerRoute.BLOCKED)
    }

    @Test
    fun aToolOrTheLockTakesTheMouseFromThePage() {
        assertThat(InputRouting.route(WebTool.RECT, interaction = true, shooting = false)).isEqualTo(PointerRoute.TOOL)
        assertThat(InputRouting.route(WebTool.POINTER, interaction = false, shooting = false)).isEqualTo(PointerRoute.LOCKED)
    }

    @Test
    fun fullTable() {
        for (tool in WebTool.entries) for (interaction in listOf(true, false)) for (shooting in listOf(true, false)) {
            val expected = when {
                shooting -> PointerRoute.BLOCKED
                tool != WebTool.POINTER -> PointerRoute.TOOL
                !interaction -> PointerRoute.LOCKED
                else -> PointerRoute.PAGE
            }
            assertThat(InputRouting.route(tool, interaction, shooting)).`as`("$tool $interaction $shooting").isEqualTo(expected)
        }
    }
}
