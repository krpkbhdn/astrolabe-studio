package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import tools.jackson.databind.json.JsonMapper

data class AnnotationAnchor(
    val selector: String,
    val xpath: String,
    val text: String,
    val tag: String,
    val rect: Rect?,
)

data class PointDto(val x: Double, val y: Double)

/** A drawn shape as the page knows it: [rel] relative to the [anchor] element box, [doc] in document px. */
data class AnnotationShapeDto(
    val type: String,
    val rel: List<PointDto>,
    val doc: List<PointDto>,
    val width: Double,
    val anchor: AnnotationAnchor?,
    val covers: List<AnnotationAnchor>,
)

data class AnnotationPin(
    val id: String,
    val n: Int,
    val anchor: AnnotationAnchor,
    val status: String,
    val kind: String = "element",
    val shapes: List<AnnotationShapeDto> = emptyList(),
    val targets: List<AnnotationAnchor> = emptyList(),
    val comment: String = "",
)

/** Builds the JS source run in the page; every dynamic value goes through JSON encoding so it cannot break out of its literal. */
object InspectorBridge {
    private val mapper = JsonMapper.builder().build()

    /** The ordered module sources run in one shared closure; a module that throws does not stop the others. */
    fun bootstrapScript(sources: List<String>): String =
        "window.__astrolabeHost = window.__astrolabeHost || (window.cefQuery ? function (s) { " +
            "window.cefQuery({request: s, onSuccess: function () {}, onFailure: function () {}}); } : function () {});\n" +
            "(function () {\n'use strict';\nvar W = window;\nif (W.__astrolabe && W.__astrolabe.version) return;\nvar C = {};\n" +
            sources.joinToString("") { "try {\n$it\n} catch (e) {}\n" } +
            "})();"

    fun setOptions(toggles: InspectorToggles): String = call(
        "setOptions",
        mapOf(
            "pick" to toggles.pick,
            "showAll" to toggles.showAll,
            "showBox" to toggles.showBox,
            "showLabels" to toggles.showLabels,
            "similar" to toggles.similar,
            "spacing" to toggles.spacing.map { it.name },
            "contrast" to toggles.contrast,
        ),
    )

    /** The service's annotation limits, so the page stops drawing where the service would refuse; sent before the first pins of every document. */
    fun setLimits(limits: AnnotationLimits): String = call(
        "setLimits",
        mapOf(
            "maxShapes" to limits.maxShapes(),
            "maxCovers" to limits.maxCovers(),
            "maxTargets" to limits.maxTargets(),
            "maxPoints" to limits.maxPoints(),
            "maxRel" to limits.maxRel(),
        ),
    )

    private val marqueePhases = setOf("preview", "commit", "cancel")
    private val selectModes = setOf("replace", "toggle")
    private val pointerKinds = setOf("move", "click", "leave")

    /** Drives hover, pins and picking from the host while real input is not forwarded to the page; [kind] is move, click or leave. */
    fun pointer(kind: String, x: Double, y: Double): String {
        require(kind in pointerKinds) { "unknown pointer kind" }
        return call("pointer", kind, x, y)
    }

    /** Shows the comment tooltip of the pin, mark or selection outline at ([x], [y]) while the page gets no real pointer input; fire and forget. */
    fun hoverAt(x: Double, y: Double): String = call("hoverAt", x, y)

    fun hoverClear(): String = call("hoverClear")

    /** Scrolls the innermost scrollable element at page point ([x], [y]), the window when none can move. */
    fun scrollBy(dx: Double, dy: Double, x: Double, y: Double): String = call("scrollBy", dx, dy, x, y)

    fun stackAt(x: Double, y: Double): String = call("stackAt", x, y)

    fun highlight(selector: String): String = call("highlight", selector)

    fun describeSelector(selector: String, reason: String): String = call("describeSelector", selector, reason)

    /** Needs a `showSimilar` api in the page script: outlines every element like the one at [selector]. */
    fun showSimilar(selector: String): String = call("showSimilar", selector)

    fun selectAnnotation(id: String): String = call("selectAnnotation", id)

    fun setAnnotations(pins: List<AnnotationPin>): String = call("setAnnotations", pins.map(::pinJson))

    /** Asks the page for the element a shape belongs to; [points] are viewport css px, the answer is a `shapeAnchored` message with the same [reqId]. */
    fun anchorShape(reqId: String, type: String, points: List<PointDto>, width: Double): String =
        call("anchorShape", reqId, mapOf("type" to type, "points" to points.map(::pointJson), "width" to width))

    /** Asks for the current viewport boxes of the draft shapes and selection; the answer is a `captureBoxes` message with the same [reqId]. */
    fun captureBoxes(reqId: String): String = call("captureBoxes", reqId)

    /** Asks which saved mark lies under ([x], [y]); the answer is a `markHit` message with the same [reqId]. */
    fun hitMark(reqId: String, x: Double, y: Double): String = call("hitMark", reqId, x, y)

    /** Asks which saved marks the shape crosses; the answer is a `marksIntersect` message with the same [reqId]. */
    fun intersectingMarks(reqId: String, type: String, points: List<PointDto>, width: Double): String =
        call("intersectingMarks", reqId, mapOf("type" to type, "points" to points.map(::pointJson), "width" to width))

    /** Outlines the saved marks with these item ids as selected (empty clears). */
    fun setSelectedMarks(ids: List<Long>): String = call("setSelectedMarks", ids)

    /** Asks for the current viewport boxes of the saved marks; the answer is a `markBoxes` message with the same [reqId]. */
    fun markBoxes(reqId: String, ids: List<Long>): String = call("markBoxes", reqId, ids)

    /** Like [markBoxes], but the page answers (as a `markBoxes` message) only after two animation frames, when its frame holds the just-saved mark. */
    fun markBoxesRenderedScript(reqId: String, ids: List<Long>): String = call("markBoxesRendered", reqId, ids)

    /** Asks for the current viewport box of the selected elements; the answer is a `selectionBox` message with the same [reqId]. */
    fun selectionBox(reqId: String): String = call("selectionBox", reqId)

    /** [phase] is preview, commit or cancel; [mode] replace or toggle. */
    fun marquee(phase: String, rect: Rect, mode: String): String {
        require(phase in marqueePhases) { "unknown marquee phase" }
        require(mode in selectModes) { "unknown select mode" }
        return call("marquee", phase, mapOf("x" to rect.x, "y" to rect.y, "w" to rect.w, "h" to rect.h), mode)
    }

    fun selectAt(x: Double, y: Double, mode: String): String {
        require(mode in selectModes) { "unknown select mode" }
        return call("selectAt", x, y, mode)
    }

    fun clearSelection(): String = call("clearSelection")

    /** Outlines the element under ([x], [y]) as the ring a click would draw. */
    fun ringPreview(x: Double, y: Double): String = call("ringPreview", x, y)

    fun clearRingPreview(): String = call("clearRingPreview")

    fun focusAnnotation(id: String): String = call("focusAnnotation", id)

    fun previewStyle(selector: String, props: Map<String, String>): String =
        call("previewStyle", mapOf("selector" to selector, "props" to props))

    fun clearPreview(): String = call("clearPreview")

    private fun pinJson(pin: AnnotationPin): Map<String, Any?> = mapOf(
        "id" to pin.id,
        "n" to pin.n,
        "anchor" to anchorJson(pin.anchor),
        "status" to pin.status,
        "kind" to pin.kind,
        "shapes" to pin.shapes.map(::shapeJson),
        "targets" to pin.targets.map(::anchorJson),
        "comment" to pin.comment,
    )

    private fun anchorJson(anchor: AnnotationAnchor): Map<String, Any?> = mapOf(
        "selector" to anchor.selector,
        "xpath" to anchor.xpath,
        "text" to anchor.text,
        "tag" to anchor.tag,
        "rect" to anchor.rect?.let { mapOf("x" to it.x, "y" to it.y, "w" to it.w, "h" to it.h) },
    )

    private fun pointJson(p: PointDto): Map<String, Any?> = mapOf("x" to p.x, "y" to p.y)

    private fun shapeJson(shape: AnnotationShapeDto): Map<String, Any?> = mapOf(
        "type" to shape.type,
        "rel" to shape.rel.map(::pointJson),
        "doc" to shape.doc.map(::pointJson),
        "width" to shape.width,
        "anchor" to shape.anchor?.let(::anchorJson),
        "covers" to shape.covers.map(::anchorJson),
    )

    private fun call(function: String, vararg args: Any?): String =
        "try{window.__astrolabe&&window.__astrolabe.$function(${args.joinToString(",") { literal(it) }})}catch(e){}"

    private fun literal(value: Any?): String = mapper.writeValueAsString(value)
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")
        .replace("</", "<\\/")
}
