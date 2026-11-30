package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.WebShape
import com.github.krpkbhdn.astrolabe.web.WebShotAnnotator
import kotlin.math.max
import kotlin.math.min

private const val PEN_EPSILON_PX = 1.5f
private const val MIN_REGION_CSS = 1.0

/** Stroke width of a drawn mark, in CSS px. */
internal const val DRAW_WIDTH_CSS = 3.0

enum class GesturePhase { PRESS, MOVE, RELEASE, LEAVE }

/** One pointer step over the canvas while a tool is active; [point] is in viewport CSS px. */
data class GestureEvent(val phase: GesturePhase, val point: GesturePoint, val shift: Boolean, val ctrl: Boolean)

/** The shape type a drawing tool produces, null for the tools that do not draw. */
internal fun WebTool.shapeType(): WebShape.Type? = when (this) {
    WebTool.PEN -> WebShape.Type.FREEHAND
    WebTool.RECT -> WebShape.Type.RECT
    WebTool.ELLIPSE -> WebShape.Type.ELLIPSE
    WebTool.ARROW -> WebShape.Type.ARROW
    WebTool.RING -> WebShape.Type.RING
    WebTool.POINTER, WebTool.SELECT -> null
}

/** A drag in progress; [constrain] is Shift (square, circle, 45 degree arrow), [dragged] stays true once the pointer travelled past a click. */
internal data class GestureDraft(
    val tool: WebTool,
    val start: GesturePoint,
    val end: GesturePoint = start,
    val stroke: StrokeDraft? = null,
    val constrain: Boolean = false,
    val dragged: Boolean = false,
) {
    fun moved(to: GesturePoint, constrain: Boolean) = copy(
        end = to, stroke = stroke?.add(to), constrain = constrain, dragged = dragged || !AnnotationGesture.isClick(start, to),
    )

    /** The points of the finished shape (clamped to [bounds]): the stroke simplified to at most [maxPoints], two corners, or tail and head. */
    fun points(bounds: GestureRect, maxPoints: Int): List<GesturePoint> =
        if (tool == WebTool.PEN) stroke?.simplified(PEN_EPSILON_PX, maxPoints).orEmpty() else shapePoints(bounds)

    /** What is painted while dragging: the raw stroke, since simplifying it on every frame is O(n log n) and only the finished mark needs it. */
    fun preview(bounds: GestureRect): List<GesturePoint> = if (tool == WebTool.PEN) stroke?.points.orEmpty() else shapePoints(bounds)

    private fun shapePoints(bounds: GestureRect): List<GesturePoint> = when (tool) {
        WebTool.RECT, WebTool.ELLIPSE -> AnnotationGesture.rectFromDrag(start, end, constrain).let { AnnotationGesture.clamp(it, bounds) }
            .let { listOf(GesturePoint(it.left, it.top), GesturePoint(it.right, it.bottom)) }
        WebTool.ARROW -> AnnotationGesture.arrowFromDrag(start, end, constrain)
            .let { listOf(AnnotationGesture.clamp(it.tail, bounds), AnnotationGesture.clamp(it.head, bounds)) }
        WebTool.PEN, WebTool.POINTER, WebTool.SELECT, WebTool.RING -> emptyList()
    }

    /** The marquee of a Select drag, in viewport CSS px. */
    fun marquee(): Rect = AnnotationGesture.rectFromDrag(start, end, false).let { Rect(it.left.toDouble(), it.top.toDouble(), it.width.toDouble(), it.height.toDouble()) }
}

internal fun selectMode(ctrl: Boolean) = if (ctrl) "toggle" else "replace"

/** A mark waiting for the page to name the element it belongs to. */
internal data class AnchorRequest(val type: WebShape.Type, val points: List<GesturePoint>, val width: Double)

/** The marks of a drawing that is not saved yet: those the page has anchored, and the requests still waiting for its answer. */
internal data class PendingDrawing(val requests: Map<String, AnchorRequest> = emptyMap(), val placing: Set<String> = emptySet()) {
    val size: Int get() = requests.size
    val isEmpty: Boolean get() = requests.isEmpty()

    fun requested(reqId: String, request: AnchorRequest) = copy(requests = requests + (reqId to request))

    /** The page named the element: the mark stays painted by the app until it is saved, but the answer timeout no longer applies. */
    fun anchored(reqId: String): PendingDrawing = if (reqId !in requests) this else copy(placing = placing + reqId)

    /** The request is over (saved, refused or timed out); an unknown id changes nothing. */
    fun settled(reqId: String): PendingDrawing = if (reqId !in requests) this else copy(requests = requests - reqId, placing = placing - reqId)

    /** Still waiting for the page's anchoring answer. */
    fun awaiting(reqId: String): Boolean = reqId in requests && reqId !in placing
}

/** What the page last reported as selected; the elements are capped by the page, [count] is the real number. */
internal data class SelectionInfo(
    val elements: List<ElementTarget> = emptyList(), val count: Int = 0, val bbox: Rect? = null,
    val container: ElementTarget? = null,
) {
    /** The item's anchor: the page's container, else the first element. */
    val anchor: ElementTarget? get() = container ?: elements.firstOrNull()

    val isEmpty: Boolean get() = count == 0 || elements.isEmpty()

    companion object {
        val NONE = SelectionInfo()

        fun of(message: InspectorMessage.Selection) = SelectionInfo(message.elements, message.count, message.bbox, message.container)
    }
}

/** The shape as stored, or null for an unknown type; the page's relative points pass through (empty for a root-anchored or ring mark, which the service accepts), the parser already bounded them. */
internal fun ShapeTarget.toShape(): WebShape? {
    val shapeType = runCatching { WebShape.Type.valueOf(type.uppercase()) }.getOrNull() ?: return null
    return WebShape(
        shapeType, anchor.toAnchor(),
        rel.map { WebShape.Point(it.x, it.y) },
        doc.map { WebShape.Point(it.x, it.y) }, width, covers.map { it.toAnchor() },
    )
}

/** The item's label in the list: the tag of its element, or what the annotation is. */
internal fun itemKindLabel(item: WebItem): String = when (item.kind()) {
    WebItemKind.DRAWING -> "Drawing"
    WebItemKind.SELECTION -> "Selection (${item.targets().size})"
    else -> item.anchor().tag().orEmpty()
}

/** Geometry of the annotated screenshot of a saved drawing or selection; all inputs are the page's current viewport CSS px. */
internal object AnnotatedCapture {
    private const val MARGIN_CSS = 48.0

    /** The box of every selected element. */
    fun boxes(reply: InspectorMessage.CaptureBoxes): List<CssRect> = reply.targets.map { CssRect(it.rect.x, it.rect.y, it.rect.w, it.rect.h) }

    /** The union of [boxes] plus the margin, clamped to the viewport; null when nothing visible remains. */
    fun region(boxes: List<CssRect>, viewWidth: Int, viewHeight: Int): CssRect? {
        if (boxes.isEmpty()) return null
        val left = max(0.0, boxes.minOf { it.x } - MARGIN_CSS)
        val top = max(0.0, boxes.minOf { it.y } - MARGIN_CSS)
        val right = min(viewWidth.toDouble(), boxes.maxOf { it.x + it.width } + MARGIN_CSS)
        val bottom = min(viewHeight.toDouble(), boxes.maxOf { it.y + it.height } + MARGIN_CSS)
        return if (right - left < MIN_REGION_CSS || bottom - top < MIN_REGION_CSS) null else CssRect(left, top, right - left, bottom - top)
    }

    /** A saved item's marks as drawn: document points shifted by the scroll into the viewport; a mark without document points (a ring) is outlined by the item's [box]. */
    fun drawnMarks(shapes: List<WebShape>, scrollX: Double, scrollY: Double, box: CssRect): List<WebShotAnnotator.Drawn> {
        val ring = WebShotAnnotator.Drawn.outline(box.x, box.y, box.width, box.height, 0)
        return shapes.map { s ->
            if (s.doc().isEmpty()) ring else WebShotAnnotator.Drawn(s.type(), s.doc().map { WebShape.Point(it.x() - scrollX, it.y() - scrollY) }, s.width(), 0)
        }.distinct()
    }

    /** [reply] with every box moved by ([dx], [dy]): the boxes were measured at another scroll than the one the screenshot is taken at. */
    fun shifted(reply: InspectorMessage.CaptureBoxes, dx: Double, dy: Double): InspectorMessage.CaptureBoxes =
        reply.copy(targets = reply.targets.map { it.copy(rect = Rect(it.rect.x + dx, it.rect.y + dy, it.rect.w, it.rect.h)) })

    /** A numbered outline per selected element. */
    fun drawn(reply: InspectorMessage.CaptureBoxes): List<WebShotAnnotator.Drawn> =
        reply.targets.map { WebShotAnnotator.Drawn.outline(it.rect.x, it.rect.y, it.rect.w, it.rect.h, it.number) }
}
