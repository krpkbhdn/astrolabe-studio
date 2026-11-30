package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.FakePageHost
import com.github.krpkbhdn.astrolabe.web.ElementAnchor
import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.WebItemStatus
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify

/** A click on a numbered pin selects its item so Delete and Backspace remove it, whatever the tool. */
class WebAnnotationsSelectionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val service = mock(WebReviewService::class.java)
    private val host = FakePageHost()
    private val view = WebView(1, host)
    init { view.shown = true }
    private val annotations = WebAnnotations(service, { error("no shot") }, { 20 }, scope, {}, {}, { true }, {})

    private fun item(id: Long, kind: WebItemKind, status: WebItemStatus = WebItemStatus.OPEN) =
        WebItem(id, 1, 1, id.toInt(), mock(ElementAnchor::class.java), "", emptyList(), status, null, null, kind, emptyList(), emptyList())

    @AfterEach
    fun stop() = scope.cancel()

    @Test
    fun `a pin click selects a drawing, shows its hint and highlights it in the page`() {
        val drawing = item(7, WebItemKind.DRAWING)
        view.pageItems = listOf(drawing)
        annotations.selectItem(view, drawing)
        assertThat(view.annotations.marks).containsExactly(7L)
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hint(7, fresh = false))
        assertThat(host.scripts.any { it.contains("setSelectedMarks") }).isTrue()
        assertThat(view.hotKeyModes().marksSelected).isTrue()
    }

    @Test
    fun `a pin click on an element item selects it without a hint and Delete removes it`() {
        val element = item(8, WebItemKind.ELEMENT)
        view.pageItems = listOf(element)
        view.annotations.tool = WebTool.POINTER
        annotations.selectItem(view, element)
        assertThat(view.annotations.marks).containsExactly(8L)
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        assertThat(WebHotKeys.resolve(java.awt.event.KeyEvent.VK_BACK_SPACE, 0, view.hotKeyModes(), false)).isEqualTo(WebAction.DeleteMarks)
        annotations.deleteMarks(view)
        verify(service, timeout(2_000)).deleteItem(1, 8)
        assertThat(view.annotations.marks).isEmpty()
    }

    @Test
    fun `a sent item is not selectable for deletion`() {
        val sent = item(9, WebItemKind.ELEMENT, WebItemStatus.SENT)
        view.pageItems = listOf(sent)
        annotations.selectItem(view, sent)
        assertThat(view.annotations.marks).isEmpty()
    }
}
