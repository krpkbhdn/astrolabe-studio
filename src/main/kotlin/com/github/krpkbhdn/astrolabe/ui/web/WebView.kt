package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageScroll
import com.github.krpkbhdn.astrolabe.ui.web.browser.WebPageHost
import com.github.krpkbhdn.astrolabe.web.DeviceCategory
import com.github.krpkbhdn.astrolabe.web.PageKey
import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebViewport
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Job

enum class WebPanelTab { INSPECTOR, ITEMS }

/** The stored key of a page address, or null for one that cannot be reviewed (about:blank, ftp and the like). */
internal fun pageKeyOf(url: String): String? = try { PageKey.of(url) } catch (_: IllegalArgumentException) { null }

/** Path of an address for a chip; the whole text when it is not a URI. */
internal fun draftPageLabel(url: String): String = runCatching { java.net.URI(url).path?.takeIf { it.isNotEmpty() } }.getOrNull() ?: url

/** Everything of a draft that Save takes with it, so the draft can be cleared before the save finishes and put back if it fails. */
internal class DraftSnapshot(
    val target: ElementTarget,
    val editing: WebItem?,
    val edits: Map<String, String>,
    val comment: String,
    val pageUrl: String,
    val pageTitle: String,
    val shot: ByteArray?,
    val viewport: WebViewport?,
)

/** A pointer position as the page point (CSS px) and the canvas offset (px). */
data class PointerSpot(val page: Offset, val canvas: Offset)

/** The pin under the pointer: its item id and the element's page rectangle. */
data class ItemPopoverState(val itemId: String, val rect: Rect?)

private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

/** What the user typed in the address field as a loadable URL: a bare host gets `http://`. */
fun normalizeUrl(typed: String): String = typed.trim().let { if (it.isEmpty() || SCHEME.containsMatchIn(it)) it else "http://$it" }

/** Observable state of one project's browser: the page, the inspector's picked element and its draft, console and panel choices. */
class WebView(val projectId: Long, val host: WebPageHost) {
    val address = TextFieldState()
    val comment = TextFieldState()
    val edits = mutableStateMapOf<String, String>()
    var toggles by mutableStateOf(InspectorToggles())
    var hovered by mutableStateOf<ElementTarget?>(null)
    var device by mutableStateOf(DeviceSelection.Responsive)
    /** The page's current layout, reported by the overlay; what a new item records as its viewport. */
    var layout by mutableStateOf<PageViewport?>(null)
    var contextMenu by mutableStateOf<ContextMenuState?>(null)
    var itemPopover by mutableStateOf<ItemPopoverState?>(null)
    /** The action waiting for the user's decision on an unsaved draft; non-null shows the unsaved-draft dialog. */
    var unsavedAction by mutableStateOf<(() -> Unit)?>(null)
    /** Canvas offset (px) where Edit from a pin opens the feedback popover; consumed by the edit it was set for. */
    internal var pinEditAnchor: Offset? = null
    /** Runs once the next Save succeeds (the unsaved-draft dialog's pending action); dropped when that Save fails. */
    internal var afterSave: (() -> Unit)? = null
    /** Bumped when the user chooses Keep editing, so the comment box takes focus back. */
    var keepEditingTick by mutableIntStateOf(0)
    /** False = page locked: the canvas sends no mouse or key input to the page, the inspector is driven by the host instead. */
    var interaction by mutableStateOf(true)
    /** The focused page element edits text (from the inspector); plain hotkeys stay out of the way. Reset on navigation. */
    var pageEditing by mutableStateOf(false)
    /** Last pointer position over the canvas; written by WebCanvas on every move, not observable. */
    var lastPointer: PointerSpot? = null
    /** Picking stays on after an element is picked (set by the Shift+I key or Shift+click on Pick). */
    var stickyPick by mutableStateOf(false)
    /** A screenshot is being taken; the screenshot actions wait for it. */
    var shooting by mutableStateOf(false)
    /** An annotated screenshot is being taken (at a send): manual captures wait, but input stays live. Not observable: no recomposition per shot. */
    @Volatile var annotationShot = false
    /** The region-select overlay is up over the canvas. */
    var regionSelecting by mutableStateOf(false)
    /** Drawing tools, the unsaved drawing and the page selection. */
    val annotations = AnnotationState()

    /** The last pins script pushed to the page; an identical push is skipped (not observable). */
    @Volatile internal var lastPins: String? = null

    /** The page scroll read when the region overlay opened; the selected region is relative to it. Null until read. */
    @Volatile var regionScroll: PageScroll? = null
    /** Some element of the Web screen holds keyboard focus (the canvas included); written by the screen, not observable. */
    @Volatile var screenFocused = false
    var picked by mutableStateOf<ElementTarget?>(null)
        private set
    var editingItem by mutableStateOf<WebItem?>(null)
        private set

    /** Changes whenever the draft is replaced, so the editable fields restart from the new values. */
    var draftGeneration by mutableIntStateOf(0)
        private set
    /** The page the draft was picked on; it may differ from [pageKey] when the page navigated meanwhile. */
    var draftPageKey by mutableStateOf<String?>(null)
        private set
    var draftPageUrl = ""
        private set
    var draftPageTitle = ""
        private set
    var draftSaving by mutableStateOf(false)
    internal var shown = false
    internal var lastShownMillis = 0L
    var pageUrl by mutableStateOf("")
    var pageTitle by mutableStateOf("")
    var pageKey by mutableStateOf<String?>(null)
    var pageItems by mutableStateOf<List<WebItem>>(emptyList())
    var selectedItemId by mutableStateOf<Long?>(null)
    var panelTab by mutableStateOf(WebPanelTab.INSPECTOR)
    var consoleOpen by mutableStateOf(false)
    var consoleFilter by mutableStateOf(ConsoleLevel.entries.toSet())
    var consoleLines by mutableStateOf<List<ConsoleLine>>(emptyList())
        private set
    internal var pendingFocus: Long? = null
    internal val jobs = CopyOnWriteArrayList<Job>()

    /** PNG of the picked element taken at pick time, so it matches what the user saw even if the page scrolls before saving. */
    @Volatile internal var pickShot: ByteArray? = null

    /** The viewport at pick time, so a device change before Save does not mislabel the item. */
    internal var pickViewport: WebViewport? = null
    private val consoleBuffer = ConsoleBuffer()

    /** The items of the page that belong to the selected device scope; pins and the list show only these. */
    val visibleItems: List<WebItem> get() = pageItems.visibleIn(device.scope)

    /** Pins that are drawn: the visible items minus the earlier review results the user chose to hide. */
    val pinItems: List<WebItem> get() = visibleItems.forPins(history, cycleOpen)

    /** Set by the state from the user's choice and from whether the pending revision has an open item. */
    var history by mutableStateOf(HistoryModes())
    var cycleOpen by mutableStateOf(false)

    fun hotKeyModes() = HotKeyModes(
        interaction, toggles.pick, contextMenu != null || unsavedAction != null || annotations.commentOpen, regionSelecting,
        annotating = annotations.active, commentReady = annotations.commentReady, marksSelected = annotations.marks.isNotEmpty(),
    )

    /** Not while another element of the screen has focus, a menu, popover or the region overlay is up, or a Swing text component holds it. */
    fun canGrabCanvasFocus() = !screenFocused && contextMenu == null && unsavedAction == null && itemPopover == null && !regionSelecting && !annotations.commentOpen &&
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner !is javax.swing.text.JTextComponent

    /** The middle of the page layout in canvas px, where a popover goes when nothing better is known. */
    internal fun layoutCentre(): Offset = layout?.let { Offset(it.widthCss / 2f, it.heightCss / 2f) } ?: Offset.Zero

    fun currentViewport(): WebViewport? = layout?.let { WebViewport(it.widthCss, it.heightCss, device.preset?.name, device.scope ?: DeviceCategory.of(it.widthCss)) }

    val styleChanges: List<StyleChange> get() = picked?.let { StyleDiff.changes(it.computed, edits) }.orEmpty()

    /** Typed work that a new pick must not overwrite. */
    val draftDirty: Boolean get() = comment.text.isNotBlank() || edits.isNotEmpty()

    /** The draft differs from what it started as: the item's stored comment and styles when editing, nothing for a new item. */
    val draftChanged: Boolean get() = DraftGuard.changed(
        comment.text.toString(), edits.toMap(), editingItem?.comment().orEmpty(), editingItem?.editedValues().orEmpty(),
    )

    /**
     * Runs [action] now when no draft would be lost (an untouched draft is cancelled silently); otherwise holds it in [unsavedAction]
     * until the user saves, discards or keeps editing.
     */
    fun guardDraft(action: () -> Unit) {
        if (picked == null) return action()
        if (draftChanged) { unsavedAction = action; return }
        if (contextMenu?.feedback == true) contextMenu = null
        discardDraft()
        action()
    }

    fun discardDraft() {
        host.runScript(InspectorBridge.clearPreview())
        clearDraft()
    }

    /** An item can be saved when it says something or changes a style. */
    val canSave: Boolean get() = picked != null && (comment.text.isNotBlank() || styleChanges.isNotEmpty())

    fun addConsole(line: ConsoleLine) {
        consoleBuffer.add(line)
        consoleLines = consoleBuffer.lines()
    }

    fun clearConsole() {
        consoleBuffer.clear()
        consoleLines = emptyList()
    }

    fun toggleLevel(level: ConsoleLevel) {
        consoleFilter = if (level in consoleFilter) consoleFilter - level else consoleFilter + level
    }

    fun beginDraft(target: ElementTarget) = replaceDraft(target, emptyMap(), "", null, pageUrl, pageTitle)

    fun beginEdit(item: WebItem) = replaceDraft(item.anchor().toTarget(), item.editedValues(), item.comment(), item, "", "")

    fun clearDraft() = replaceDraft(null, emptyMap(), "", null, "", "")

    internal fun snapshotDraft(): DraftSnapshot? =
        picked?.let { DraftSnapshot(it, editingItem, edits.toMap(), comment.text.toString(), draftPageUrl, draftPageTitle, pickShot, pickViewport) }

    internal fun restoreDraft(draft: DraftSnapshot) {
        replaceDraft(draft.target, draft.edits, draft.comment, draft.editing, draft.pageUrl, draft.pageTitle)
        pickShot = draft.shot
        pickViewport = draft.viewport
    }

    private fun replaceDraft(target: ElementTarget?, values: Map<String, String>, text: String, item: WebItem?, url: String, title: String) {
        draftPageUrl = url
        draftPageTitle = title
        draftPageKey = pageKeyOf(url)
        picked = target
        pickShot = null
        pickViewport = null
        editingItem = item
        edits.clear()
        edits.putAll(values)
        if (text.isEmpty()) comment.clearText() else comment.setTextAndPlaceCursorAtEnd(text)
        draftGeneration++
        if (target != null) panelTab = WebPanelTab.INSPECTOR
    }
}
