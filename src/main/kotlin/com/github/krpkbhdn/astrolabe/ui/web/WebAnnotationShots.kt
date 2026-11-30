package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotFit
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import com.github.krpkbhdn.astrolabe.web.WebShotSettings
import kotlin.coroutines.CoroutineContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

private val LOG = LoggerFactory.getLogger(WebAnnotationShots::class.java)
private const val SHOOTABLE_POLL_MILLIS = 50L

/**
 * Eager annotated shots: the frame the app already shows is cropped around a mark right after the page has drawn it (the page's
 * two-frame answer, then a forced paint), so nothing is hidden, frozen or re-captured. One shot at a time per browser; a miss writes no
 * file and is logged by class only, the caller decides (a send reports shotless items once, see [MissingShots]).
 */
internal class WebAnnotationShots(
    private val service: WebReviewService,
    private val settings: () -> WebShotSettings,
    private val scope: CoroutineScope,
    private val ioContext: CoroutineContext,
    private val canShoot: (WebView) -> Boolean,
    private val attach: () -> Boolean,
) {
    /** The shot of a saved or merged mark, started in the background and tracked until it ends. */
    fun shootMark(view: WebView, itemId: Long) {
        if (!attach()) return
        launchShot(view) {
            ioContext.io { service.clearScreenshot(itemId) }   // a merged mark's old crop (even one saved late) must not stand in for the new one
            val reply = askPage<InspectorMessage.MarkBoxes>(view) { InspectorBridge.markBoxesRenderedScript(it, listOf(itemId)) } ?: return@launchShot
            val rect = reply.boxes.firstOrNull { it.id == itemId }?.rect ?: return@launchShot
            take(view, itemId, listOf(CssRect(rect.x, rect.y, rect.w, rect.h)))
        }
    }

    /** The shot of a just saved SELECTION item, finished before the caller clears the selection whose outlines and badges are in the frame. */
    suspend fun shootSelection(view: WebView, itemId: Long) {
        startSelectionShot(view, itemId)?.join()
    }

    /** Starts the selection shot without waiting, so the caller can end its own busy state while the shot is tracked in [shotJobs]. */
    fun startSelectionShot(view: WebView, itemId: Long): Job? {
        if (!attach()) return null
        return launchShot(view) {
            val reply = askPage<InspectorMessage.CaptureBoxes>(view) { InspectorBridge.captureBoxes(it) } ?: return@launchShot
            take(view, itemId, AnnotatedCapture.boxes(reply))
        }
    }

    /** Waits for the shots in flight, at most [timeoutMillis]; a send reads the items only afterwards. */
    suspend fun awaitInFlight(view: WebView, timeoutMillis: Long) {
        withTimeoutOrNull(timeoutMillis) { view.annotations.shotJobs.toList().joinAll() }
    }

    private fun launchShot(view: WebView, work: suspend () -> Unit): Job {
        val jobs = view.annotations.shotJobs
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                view.annotations.shotLock.withLock { work() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                LOG.warn("Annotated screenshot failed: {}", e.javaClass.simpleName)
            }
        }
        jobs += job
        job.invokeOnCompletion { jobs -= job }
        job.start()
        return job
    }

    /**
     * Crops the shown frame around [boxes] once it is newer than the page's answer; no region, no newer frame, a busy user capture, a page that
     * scrolled since the answer or one that is no longer shootable when the crop is taken (or after it) means no file.
     */
    private suspend fun take(view: WebView, itemId: Long, boxes: List<CssRect>) {
        val layout = view.layout ?: return
        val region = AnnotatedCapture.region(boxes, layout.widthCss, layout.heightCss) ?: return
        val scrollAtAnswer = ioContext.io { view.host.scrollOffset() }
        val wait = settings().frameWait().toMillis()
        if (!awaitShootable(view, wait) || !awaitFreshFrame(view, wait)) return
        val fit = settings().let { ShotFit(it.shortSide(), it.longSide()) }
        val png = ioContext.io {
            val scrollNow = view.host.scrollOffset()
            val moved = scrollAtAnswer != null && scrollNow != null && scrollAtAnswer != scrollNow
            // the user capture may have started during the frame wait; its hidden overlay would be missing from the crop
            if (moved || !shootable(view)) return@io null
            view.host.capture(floor(region.x).toInt(), floor(region.y).toInt(), max(1, ceil(region.width).toInt()), max(1, ceil(region.height).toInt()), fit)
        } ?: return
        if (!shootable(view)) return   // one that started during the capture itself
        ioContext.io { service.saveScreenshot(itemId, png) }
    }

    private fun shootable(view: WebView) = view.shown && canShoot(view)

    /** A user capture (DevTools, overlay hidden) or a hidden page has no marks in its frame: wait for it to end, bounded. */
    private suspend fun awaitShootable(view: WebView, waitMillis: Long): Boolean = withTimeoutOrNull(waitMillis) {
        while (!shootable(view)) delay(SHOOTABLE_POLL_MILLIS)
        true
    } == true

    private suspend fun awaitFreshFrame(view: WebView, waitMillis: Long): Boolean {
        val before = view.host.frame.value?.version ?: return false
        view.host.requestPaint()
        return withTimeoutOrNull(waitMillis) { view.host.frame.first { (it?.version ?: before) > before } } != null
    }
}
