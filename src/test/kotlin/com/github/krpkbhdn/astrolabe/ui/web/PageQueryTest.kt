@file:OptIn(ExperimentalCoroutinesApi::class)

package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.WebPageHost
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock

/** One query to the page: its reply, the timeout and the waiter bookkeeping. */
class PageQueryTest {
    private val fx = AnnotationFixture()
    private val view = fx.view

    private fun asking() = fx.scope.async { askPage<InspectorMessage.MarkHit>(view) { InspectorBridge.hitMark(it, 1.0, 2.0) } }

    @Test
    fun `the page's reply completes the query and leaves no waiter behind`() {
        val query = asking()
        fx.step()
        assertThat(view.annotations.markWaiters).hasSize(1)
        fx.answer("hitMark") { InspectorMessage.MarkHit(it, 7L) }
        assertThat(query.getCompleted()?.id).isEqualTo(7L)
        assertThat(view.annotations.markWaiters).isEmpty()
    }

    @Test
    fun `no reply ends the query with null after the timeout, not before`() {
        val query = asking()
        fx.tick(ASK_TIMEOUT_MILLIS - 1)
        assertThat(query.isCompleted).isFalse()
        fx.tick(1)
        assertThat(query.getCompleted()).isNull()
        assertThat(view.annotations.markWaiters).isEmpty()
    }

    @Test
    fun `a reply of another type is not taken`() {
        val query = asking()
        fx.step()
        fx.answer("hitMark") { InspectorMessage.MarksIntersect(it, emptyList()) }
        assertThat(query.getCompleted()).isNull()
    }

    @Test
    fun `a host that throws leaks no waiter`() {
        val host = mock(WebPageHost::class.java)
        doThrow(IllegalStateException("closed")).`when`(host).runScript(anyString())
        val broken = WebView(1, host)
        val query = fx.scope.async { askPage<InspectorMessage.MarkHit>(broken) { InspectorBridge.hitMark(it, 1.0, 2.0) } }
        fx.step()
        assertThatThrownBy { query.getCompleted() }.isInstanceOf(IllegalStateException::class.java)
        assertThat(broken.annotations.markWaiters).isEmpty()
    }
}
