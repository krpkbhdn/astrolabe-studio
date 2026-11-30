package com.github.krpkbhdn.astrolabe.ui.web.browser

import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InspectorBudgetTest {
    private var clock = 0L
    private val budget = InspectorBudget { clock }
    private val big = """{"type":"selection","elements":[]}"""
    private val hover = """{"type":"hover","target":{}}"""
    private val pick = """{"type":"pick","target":{}}"""

    @Test
    fun `big messages have a small budget of their own that renews every second`() {
        val first = List(20) { budget.tryAcquire(big) }
        assertThat(first.count { it }).isEqualTo(10)
        assertThat(budget.tryAcquire(pick)).describedAs("picks keep their own budget").isTrue()
        clock += TimeUnit.SECONDS.toNanos(1)
        assertThat(budget.tryAcquire(big)).isTrue()
    }

    @Test
    fun `hover cannot use up the budget of other messages`() {
        repeat(100) { budget.tryAcquire(hover) }
        assertThat(budget.tryAcquire(hover)).isFalse()
        assertThat(budget.tryAcquire(pick)).isTrue()
    }
}
