package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.review.ReviewService
import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotArea
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/** A viewport region shot (what a send takes) leaves the page as it was: `ASTROLABE_REAL_JCEF=1 ./gradlew test --tests "*AnnotatedShotRealTest"`. No waits on the clock. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AnnotatedShotRealTest {
    private val page = RealBrowserHarness("annotated-shot", "annotations.html")
    private val limits = ReviewService.CaptureLimits(32_767, 64_000_000, 52_428_800)
    private val probe = "Math.round(scrollY) + '/' + innerWidth + '/' + devicePixelRatio + '/' + getComputedStyle(document.getElementById('__astrolabe-root')).display"

    @BeforeAll
    fun start() = page.start()

    @AfterAll
    fun stop() = page.stop()

    @Test
    fun `a region shot leaves scroll, size, density and the overlay as they were`() {
        page.evaluate("(document.body.style.minHeight = '4000px', window.scrollTo(0, 700), new Promise(function (r) { requestAnimationFrame(function () { r(1); }); }))")
        val before = page.evaluate(probe).asString()

        val shot = page.onHost { it.screenshot(ShotArea.Region(0.0, 0.0, 300.0, 200.0), limits) }

        assertThat(shot).isNotNull()
        assertThat(page.evaluate(probe).asString()).isEqualTo(before).startsWith("700/").endsWith("/block")
    }

    @Test
    fun `freezing around a capture leaves the host unfrozen`() {
        val shot = page.onHost { host ->
            host.freezeFrame(true)
            try {
                host.screenshot(ShotArea.Region(0.0, 0.0, 100.0, 100.0), limits)
            } finally {
                host.freezeFrame(false)
            }
        }

        assertThat(shot).isNotNull()
        page.shot()   // waits for a newly published frame: paints flow again once released
    }
}
