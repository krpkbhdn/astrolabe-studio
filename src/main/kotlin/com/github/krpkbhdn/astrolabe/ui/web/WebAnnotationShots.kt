package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.PageScroll
import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotArea
import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotLimits
import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import com.github.krpkbhdn.astrolabe.web.WebShotAnnotator
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

private val LOG = LoggerFactory.getLogger(WebAnnotationShots::class.java)
private const val FLUSH_TIMEOUT_MILLIS = 3_000L
private const val SHOOTABLE_WAIT_MILLIS = 300L
private const val SHOOTABLE_TRIES = 10

/** The page's boxes of a selection and the scroll they were measured at, taken while the selection still stood. */
internal class SelectionShot(val reply: InspectorMessage.CaptureBoxes?, val scroll: PageScroll?)

/**
 * The ONE queue of annotated shots per browser: a capture at a time, started only while no gesture or placement is under way, and it
 * never touches the input or any observable state (`view.shooting` stays for the user's own captures) and freezes the shown frame meanwhile. Nothing here raises a notice: the item is already
 * saved, so a miss is logged by class only and the caller decides (a send reports it once).
 */
internal class WebAnnotationShots(
    private val service: WebReviewService,
    private val limits: () -> ShotLimits,
    private val ioContext: CoroutineContext,
    private val canShoot: (WebView) -> Boolean,
) {
    private suspend fun capturing(view: WebView, work: suspend () -> ShotOutcome): ShotOutcome = view.annotations.shotLock.withLock {
        if (!awaitShootable(view)) return@withLock ShotOutcome.BUSY
        view.annotationShot = true
        view.host.freezeFrame(true)   // the overlay is hidden for the capture: the user keeps seeing the frame from before it
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            LOG.warn("Annotated screenshot failed: {}", e.javaClass.simpleName)
            ShotOutcome.FAILED
        } finally {
            view.host.freezeFrame(false)
            view.annotationShot = false
        }
    }

    private suspend fun awaitShootable(view: WebView): Boolean {
        val a = view.annotations
        repeat(SHOOTABLE_TRIES) {
            if (canShoot(view) && a.gesture == null && a.drawing.isEmpty) return true
            delay(SHOOTABLE_WAIT_MILLIS)
        }
        return false
    }

    /** A selection item is photographed with the boxes taken while its selection stood, moved by whatever the page scrolled since; no boxes in view is a skip, not an error. */
    suspend fun attach(view: WebView, item: WebItem, shot: SelectionShot): ShotOutcome = capturing(view) {
        val reply = shot.reply ?: return@capturing ShotOutcome.FAILED
        val layout = view.layout ?: return@capturing ShotOutcome.SKIPPED
        val now = ioContext.io { view.host.scrollOffset() } ?: return@capturing ShotOutcome.FAILED
        val moved = shot.scroll?.let { AnnotatedCapture.shifted(reply, it.x - now.x, it.y - now.y) } ?: reply
        val region = AnnotatedCapture.region(AnnotatedCapture.boxes(moved), layout.widthCss, layout.heightCss) ?: return@capturing ShotOutcome.SKIPPED
        val png = ioContext.io { shoot(view, region) { AnnotatedCapture.drawn(moved) } } ?: return@capturing ShotOutcome.FAILED
        ioContext.io { service.saveScreenshot(item.id(), png) }
        ShotOutcome.SAVED
    }

    /**
     * One query for every item's box and ONE viewport capture, from which each item's region is cut; an item whose region the capture does not
     * cover (cut by the size limits) gets its own capture. Outcomes are written into [outcomes]; an item left FAILED had no box or shot.
     */
    private suspend fun shootAll(view: WebView, ids: List<Long>, outcomes: MutableMap<Long, ShotOutcome>) {
        val items = ids.mapNotNull { id -> view.pageItems.firstOrNull { it.id() == id } }   // an id not on the page is alive elsewhere: the caller counts it missing
        ids.filter { id -> items.none { it.id() == id } }.forEach { outcomes[it] = ShotOutcome.SKIPPED }
        val layout = view.layout
        if (items.isEmpty() || layout == null) return
        val reply = askPage<InspectorMessage.MarkBoxes>(view) { InspectorBridge.markBoxes(it, items.map { item -> item.id() }) } ?: return
        val boxes = HashMap<Long, CssRect>()
        val regions = LinkedHashMap<Long, CssRect>()
        items.forEach { item ->
            val box = reply.boxes.firstOrNull { it.id == item.id() }?.rect?.let { CssRect(it.x, it.y, it.w, it.h) }
            val region = box?.let { AnnotatedCapture.region(listOf(it), layout.widthCss, layout.heightCss) }
            if (box != null && region != null) {
                boxes[item.id()] = box
                regions[item.id()] = region
            } else {
                outcomes[item.id()] = ShotOutcome.SKIPPED   // scrolled out of view
            }
        }
        if (regions.isEmpty()) return
        val scroll = ioContext.io { view.host.scrollOffset() } ?: return
        val whole = ShotArea.Region(0.0, 0.0, layout.widthCss.toDouble(), layout.heightCss.toDouble(), scroll)
        val shot = ioContext.io { view.host.screenshot(whole, limits()) } ?: return
        val crops = ShotCrops.plan(regions, shot.cssWidth, shot.cssHeight, shot.widthPx, shot.heightPx)
        regions.forEach { (id, region) ->
            val item = items.first { it.id() == id }
            val box = boxes.getValue(id)
            val png = ioContext.io {
                val crop = crops[id]
                val cropped = crop?.let { c -> ShotCrops.cut(shot.bytes, c)?.let { WebShotAnnotator.annotate(it, WebShotAnnotator.Region(c.css.x, c.css.y, c.css.width, c.css.height), AnnotatedCapture.drawnMarks(item.shapes(), scroll.x, scroll.y, box)) } }
                cropped ?: shoot(view, region) { AnnotatedCapture.drawnMarks(item.shapes(), it.x, it.y, box) }
            } ?: return@forEach
            ioContext.io { service.saveScreenshot(id, png) }
            outcomes[id] = ShotOutcome.SAVED
        }
    }

    /**
     * Takes the annotated screenshot of every item changed since its last one in one capture session and within a bound. An item deleted or
     * merged away needs none; one that is alive but not on the current page, or scrolled out, is missing. Returns the outcomes of the missing
     * ones, which stay pending for the next send.
     */
    suspend fun flush(view: WebView): List<ShotOutcome> {
        val a = view.annotations
        val dirty = a.shots.take()
        if (dirty.isEmpty()) return emptyList()
        val outcomes = LinkedHashMap<Long, ShotOutcome>()
        aliveAmong(view, dirty).forEach { outcomes[it] = ShotOutcome.FAILED }   // until each one is done, a timeout counts it as missing
        val ids = outcomes.keys.toList()
        withTimeoutOrNull(FLUSH_TIMEOUT_MILLIS) {
            if (capturing(view) { shootAll(view, ids, outcomes); ShotOutcome.SAVED } == ShotOutcome.BUSY) ids.forEach { outcomes[it] = ShotOutcome.BUSY }
        }
        val missing = outcomes.filterValues { it != ShotOutcome.SAVED }
        missing.keys.forEach(a.shots::mark)
        return missing.values.toList()
    }

    /** Alive = still an item of the revision, wherever it is shown; a lookup that fails treats every id as alive, so nothing is lost silently. */
    private suspend fun aliveAmong(view: WebView, ids: List<Long>): List<Long> = try {
        val alive = ioContext.io { service.allItems(service.currentRevision(view.projectId).id()) }.map { it.id() }.toSet()
        ids.filter { it in alive }
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        LOG.warn("Could not list the items before the send: {}", e.javaClass.simpleName)
        ids
    }

    /** Photographs [region] (the overlay is hidden by the host) and draws the marks [drawn] picks for the current scroll onto it; blocking, IO threads only. */
    private fun shoot(view: WebView, region: CssRect, drawn: (PageScroll) -> List<WebShotAnnotator.Drawn>): ByteArray? {
        val scroll = view.host.scrollOffset() ?: return null
        val shot = view.host.screenshot(ShotArea.Region(region.x, region.y, region.width, region.height, scroll), limits()) ?: return null
        return WebShotAnnotator.annotate(shot.bytes, WebShotAnnotator.Region(region.x, region.y, shot.cssWidth, shot.cssHeight), drawn(scroll))
    }
}
