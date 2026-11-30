package com.github.krpkbhdn.astrolabe.ui.web.browser

import com.github.krpkbhdn.astrolabe.ui.web.InspectorMessage

/** Per-page message budgets by kind: hover and big messages each have their own, so neither can use up the picks and clicks (or each other). */
class InspectorBudget(now: () -> Long = System::nanoTime) {
    private val general = PerSecondLimit(GENERAL_PER_SECOND, now)
    private val hover = PerSecondLimit(HOVER_PER_SECOND, now)
    private val large = PerSecondLimit(LARGE_PER_SECOND, now)

    fun tryAcquire(json: String): Boolean = when {
        json.startsWith(HOVER_PREFIX) -> hover.tryAcquire()
        InspectorMessage.isLarge(json) -> large.tryAcquire()
        else -> general.tryAcquire()
    }

    private companion object {
        const val HOVER_PREFIX = "{\"type\":\"hover\""
        const val GENERAL_PER_SECOND = 100
        const val HOVER_PER_SECOND = 40
        const val LARGE_PER_SECOND = 10   // a big message is up to 512 KB: 100 of them a second would be 50 MB/s of parsing
    }
}
