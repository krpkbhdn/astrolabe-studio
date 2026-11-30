package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.state.io
import com.github.krpkbhdn.astrolabe.ui.state.runGuarded
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageEvent
import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

private val LOG = LoggerFactory.getLogger(WebPageEvents::class.java)
private const val HIDDEN_ITEM_NOTICE = "That item is hidden by the history filter"
private const val BLANK_PAGE = "about:blank"
private const val RESTORE_RETRY_MILLIS = 3_000L

/** What the page tells us: console lines, inspector messages and page changes, and the pins and options pushed back into it. */
internal class WebPageEvents(
    private val service: WebReviewService,
    private val drafts: WebDrafts,
    private val scope: CoroutineScope,
    private val reportError: (String) -> Unit,
    private val context: WebContextActions,
    private val annotations: WebAnnotations,
    private val limits: () -> AnnotationLimits,
    private val pinActions: WebPinActions = WebPinActions(),
) {
    suspend fun onEvent(view: WebView, event: PageEvent) {
        when (event) {
            is PageEvent.Console -> view.addConsole(ConsoleLine(event.level, event.text, event.source, event.line, System.currentTimeMillis()))
            is PageEvent.LoadFailed -> {
                val message = "Could not load ${event.url}: ${event.error}"
                view.addConsole(ConsoleLine(ConsoleLevel.ERROR, message, event.url, 0, System.currentTimeMillis()))
                reportError(message)
            }
            is PageEvent.Inspector -> withContext(Dispatchers.Default) { InspectorMessage.parse(event.json, limits()) }?.let { onInspector(view, it) }
        }
    }

    suspend fun restoreLastPage(view: WebView) {
        val last = io { service.pages(view.projectId) }.lastOrNull()?.lastUrl() ?: return
        if (!isBlankPage(view.host.page.value.url)) return
        view.host.load(last)
        // a load issued right after the browser opened can be dropped; one retry if no page shows up
        if (withTimeoutOrNull(RESTORE_RETRY_MILLIS) { view.host.page.first { !isBlankPage(it.url) } } == null) view.host.load(last)
    }

    private fun isBlankPage(url: String) = url.isEmpty() || url == BLANK_PAGE

    /**
     * Loads the page's items and pushes pins into it; also resolves a pending jump to an item. [newPage] (the page document is new, so it
     * knows no options or pins yet) also pushes the options and the pins unconditionally; otherwise nothing is sent when nothing changed.
     */
    suspend fun refreshPage(view: WebView, newPage: Boolean = false) {
        if (newPage) {
            annotations.documentChanged(view)
            view.lastPins = null   // the new document knows no pins, even when the early return below skips the push
            view.host.runScript(InspectorBridge.setLimits(limits()))
        }
        val key = view.pageKey
        val items = if (key == null) emptyList() else io { service.items(view.projectId, key) }
        if (pageKeyOf(view.host.page.value.url) != key) return
        if (items != view.pageItems) view.pageItems = items
        if (newPage) view.host.runScript(InspectorBridge.setOptions(view.toggles.effective()))
        pushPins(view, force = newPage)
        view.pendingFocus?.let { id ->
            view.pendingFocus = null
            if (view.pinItems.any { it.id() == id }) view.host.runScript(InspectorBridge.focusAnnotation(id.toString()))
            else reportError(HIDDEN_ITEM_NOTICE)
        }
    }

    /** Sends the pins of the items visible for the current device scope; each keeps its own number. The page keeps what did not change, and an identical push is not sent at all. */
    fun pushPins(view: WebView, force: Boolean = false) {
        val script = InspectorBridge.setAnnotations(view.pinItems.map(WebItem::toPin))
        if (!force && script == view.lastPins) return
        view.lastPins = script
        view.host.runScript(script)
    }

    /** Pick mode is the page's permission to send elements; a pick over typed work asks the user first. */
    fun setToggles(view: WebView, toggles: InspectorToggles) {
        if (!toggles.pick) view.stickyPick = false
        view.toggles = toggles
        view.host.runScript(InspectorBridge.setOptions(toggles.effective()))
    }

    private suspend fun onInspector(view: WebView, message: InspectorMessage) {
        when (message) {
            is InspectorMessage.Ready -> pageChanged(view, message.title)
            is InspectorMessage.Navigated -> pageChanged(view, message.title)
            is InspectorMessage.Hover -> if (view.toggles.pick) view.hovered = message.target
            is InspectorMessage.Pick -> if (view.toggles.pick) onPick(view, message.target)
            InspectorMessage.PickCancel -> setToggles(view, view.toggles.copy(pick = false))
            is InspectorMessage.Stack -> context.onStack(view, message)
            is InspectorMessage.Inspect -> context.onInspect(view, message)
            is InspectorMessage.ModuleError -> LOG.debug("Inspector module {} reported an error", message.module)
            is InspectorMessage.AnnotationHover -> pinActions.onHover(view, message)
            InspectorMessage.AnnotationLeave -> pinActions.onLeave(view)
            is InspectorMessage.Editing -> view.pageEditing = message.on
            is InspectorMessage.ShapeAnchored -> annotations.onAnchored(view, message)
            is InspectorMessage.Selection -> annotations.onSelection(view, message)
            is InspectorMessage.CaptureBoxes -> annotations.onMarkReply(view, message.reqId, message)
            is InspectorMessage.MarkHit -> annotations.onMarkReply(view, message.reqId, message)
            is InspectorMessage.MarksIntersect -> annotations.onMarkReply(view, message.reqId, message)
            is InspectorMessage.MarkBoxes -> annotations.onMarkReply(view, message.reqId, message)
            is InspectorMessage.SelectionBox -> annotations.onMarkReply(view, message.reqId, message)
            is InspectorMessage.AnnotationClick -> view.visibleItems.firstOrNull { it.id().toString() == message.id }?.let {
                view.selectedItemId = it.id()
                annotations.selectItem(view, it)
                view.panelTab = WebPanelTab.ITEMS
                pinActions.emphasiseSelection(view)
            }
        }
    }

    /** A pick ends pick mode, except sticky pick: it stays on and opens the feedback popover at the pointer. */
    private fun onPick(view: WebView, target: ElementTarget) = view.guardDraft { startPick(view, target) }

    private fun startPick(view: WebView, target: ElementTarget) {
        WebContextActions.clearSimilar(view)
        if (view.stickyPick) {
            context.openFeedbackAt(view, target, view.lastPointer?.canvas ?: view.layoutCentre())
            view.host.runScript(InspectorBridge.setOptions(view.toggles.effective()))
        } else {
            view.beginDraft(target)
            setToggles(view, view.toggles.copy(pick = false))
            drafts.captureAtPick(view, target)
        }
    }

    /** The page address is the browser's own, never the one the page claims in its message, so a hostile page cannot ask for another page's items. */
    private suspend fun pageChanged(view: WebView, title: String) {
        val url = view.host.page.value.url
        val key = pageKeyOf(url)
        if (key != view.pageKey) {
            if (!view.draftDirty) view.clearDraft()
            view.selectedItemId = null
            annotations.pageChanged(view)
        }
        context.reset(view)
        view.itemPopover = null
        if (key != null && url != view.pageUrl) scope.launch { runGuarded(reportError) { io { service.touchPage(view.projectId, url, title) } } }
        view.pageUrl = url
        view.pageTitle = title
        view.pageKey = key
        view.hovered = null
        view.pageEditing = false
        runGuarded(reportError) { refreshPage(view, newPage = true) }
    }
}
