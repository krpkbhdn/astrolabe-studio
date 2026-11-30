package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.FakePageHost
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageState
import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class WebPageEventsTest {
    private val url = "http://localhost:3000/app"
    private val service = mock(WebReviewService::class.java)
    private val events = WebPageEvents(
        service, mock(WebDrafts::class.java), TestScope(), {}, mock(WebContextActions::class.java), mock(WebAnnotations::class.java),
        { AnnotationLimits(20, 10, 200, 512, 4.0) },
    )
    private val host = FakePageHost()
    private val view = WebView(1, host).apply { pageKey = pageKeyOf(url) }

    init {
        `when`(service.items(1L, view.pageKey!!)).thenReturn(emptyList())
        host.page.value = PageState(url = url)
    }

    private fun pinPushes() = host.scripts.count { it.contains("setAnnotations") }

    @Test
    fun `an identical pin push is skipped until a new document needs it again`() = runTest {
        events.refreshPage(view, newPage = true)
        assertThat(host.scripts.first()).contains("setLimits")
        assertThat(pinPushes()).isEqualTo(1)

        events.pushPins(view)
        assertThat(pinPushes()).describedAs("identical").isEqualTo(1)

        events.refreshPage(view, newPage = true)
        assertThat(pinPushes()).describedAs("a new document knows no pins").isEqualTo(2)
    }

    @Test
    fun `a new document forgets the last pins even when its refresh returns early`() = runTest {
        events.refreshPage(view, newPage = true)
        view.pageKey = "other"

        events.refreshPage(view, newPage = true)

        assertThat(view.lastPins).isNull()
        assertThat(host.scripts.count { it.contains("setLimits") }).isEqualTo(2)
    }
}
