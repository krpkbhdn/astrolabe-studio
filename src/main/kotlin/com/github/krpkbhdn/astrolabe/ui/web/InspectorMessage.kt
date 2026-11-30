package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

data class Rect(val x: Double, val y: Double, val w: Double, val h: Double)

data class BoxEdges(val t: Double, val r: Double, val b: Double, val l: Double)

data class BoxModel(val margin: BoxEdges, val border: BoxEdges, val padding: BoxEdges, val contentW: Double, val contentH: Double)

data class SourceHint(val component: String?, val file: String?, val line: Int?)

data class ContrastReading(val ratio: Double, val fg: String, val bg: String, val large: Boolean, val aa: Boolean, val aaa: Boolean)

/** One layer of the stack under a point: enough to list it and to find it again by selector. */
data class LiteTarget(val selector: String, val tag: String, val id: String, val stableClasses: List<String>, val rect: Rect?)

data class ElementTarget(
    val selector: String,
    val xpath: String,
    val tag: String,
    val id: String,
    val classes: List<String>,
    val text: String,
    val outerHtml: String,
    val rect: Rect?,
    val viewportRect: Rect?,
    val computed: Map<String, String>,
    val box: BoxModel?,
    val sourceHint: SourceHint?,
    val frame: String?,
    val pageUrl: String?,
    val contrast: ContrastReading? = null,
    val similarCount: Int = 0,
    val stableClasses: List<String> = emptyList(),
)

data class ShapePoint(val x: Double, val y: Double)

data class ShapeTarget(
    val type: String,
    val rel: List<ShapePoint>,
    val doc: List<ShapePoint>,
    val width: Double,
    val anchor: ElementTarget,
    val covers: List<ElementTarget>,
)

/** A message sent by the injected inspector through `window.__astrolabeHost`. */
sealed interface InspectorMessage {
    data class Ready(val url: String, val title: String) : InspectorMessage
    data class Navigated(val url: String, val title: String) : InspectorMessage
    data class Hover(val target: ElementTarget) : InspectorMessage
    data class Pick(val target: ElementTarget) : InspectorMessage
    data object PickCancel : InspectorMessage
    data class AnnotationClick(val id: String) : InspectorMessage
    data class Stack(val x: Double, val y: Double, val items: List<LiteTarget>) : InspectorMessage
    data class Inspect(val reason: String, val target: ElementTarget) : InspectorMessage
    data class AnnotationHover(val id: String, val rect: Rect?) : InspectorMessage
    data object AnnotationLeave : InspectorMessage
    data class Editing(val on: Boolean) : InspectorMessage
    /** The page's answer to `anchorShape`; [shape] is null when no element could be found for it. [hits]: ids of the saved marks the shape crosses, computed by the page in the same call; null = the page did not say (ask separately). */
    data class ShapeAnchored(val reqId: String, val shape: ShapeTarget?, val hits: List<Long>? = null) : InspectorMessage
    /** [container] is the common ancestor the item anchors to (null when the page named none), [dropped] the elements it left out of [elements]. */
    data class Selection(
        val elements: List<ElementTarget>, val count: Int, val capped: Boolean, val bbox: Rect?,
        val container: ElementTarget? = null, val dropped: Int = 0,
    ) : InspectorMessage

    /** A selected element as the page lays it out now, in viewport CSS px. */
    data class BoxTarget(val rect: Rect, val number: Int)

    /** The page's answer to `captureBoxes`: only what is visible. */
    data class CaptureBoxes(val reqId: String, val targets: List<BoxTarget>) : InspectorMessage
    /** The page's answer to `hitMark`: the saved item under the point, null for none. */
    data class MarkHit(val reqId: String, val id: Long?) : InspectorMessage
    /** The page's answer to `intersectingMarks`: ids of the saved items whose marks the probe shape crosses. */
    data class MarksIntersect(val reqId: String, val ids: List<Long>) : InspectorMessage
    data class MarkBox(val id: Long, val rect: Rect)
    /** The page's answer to `markBoxes`: current viewport boxes of the asked items that are visible. */
    data class MarkBoxes(val reqId: String, val boxes: List<MarkBox>) : InspectorMessage
    /** The page's answer to `selectionBox`: the visible selection's viewport box, null when none of it is visible. */
    data class SelectionBox(val reqId: String, val box: Rect?) : InspectorMessage
    data class ModuleError(val module: String, val message: String) : InspectorMessage

    companion object {
        const val MAX_MESSAGE_CHARS = 64 * 1024
        const val MAX_LARGE_MESSAGE_CHARS = 512 * 1024
        private val LARGE_PREFIXES = listOf("{\"type\":\"selection\"", "{\"type\":\"shapeAnchored\"", "{\"type\":\"captureBoxes\"")

        /** Only the types that carry whole elements or shapes may be big; the page puts `type` first. */
        fun maxChars(json: String): Int = if (isLarge(json)) MAX_LARGE_MESSAGE_CHARS else MAX_MESSAGE_CHARS

        fun isLarge(json: String): Boolean = LARGE_PREFIXES.any(json::startsWith)

        private val mapper = JsonMapper.builder().build()

        /** Untrusted page input: returns null for anything malformed, oversized or of the wrong type, never throws. [limits] bound what a page may report in one message. */
        fun parse(json: String?, limits: AnnotationLimits): InspectorMessage? {
            if (json == null || json.length > maxChars(json)) return null
            return try {
                val root = mapper.readTree(json)
                if (root == null || !root.isObject) null else InspectorMessageReader.read(root, limits)
            } catch (_: Exception) {
                null
            } catch (_: StackOverflowError) {
                null
            }
        }
    }
}

private object InspectorMessageReader {
    private const val MAX_URL = 2000
    private const val MAX_TITLE = 500
    private const val MAX_SELECTOR = 1000
    private const val MAX_TEXT = 200
    private const val MAX_HTML = 2000
    private const val MAX_VALUE = 200
    private const val MAX_COMPUTED = 60
    private const val MAX_CLASSES = 30
    private const val MAX_STACK = 20
    private const val MAX_MARK_IDS = 200
    private const val MAX_SIMILAR = 100_000
    private const val MAX_SHAPE_WIDTH = 100.0
    private val SHAPE_TYPES = setOf("freehand", "rect", "ellipse", "arrow", "ring")
    // hostile-input bounds that are not service limits
    private const val MAX_COORDINATE = 1e6
    private const val MAX_ID_DIGITS = 18

    fun read(node: JsonNode, limits: AnnotationLimits): InspectorMessage? = when (text(node, "type", 50)) {
        "ready" -> InspectorMessage.Ready(text(node, "url", MAX_URL).orEmpty(), text(node, "title", MAX_TITLE).orEmpty())
        "navigated" -> InspectorMessage.Navigated(text(node, "url", MAX_URL).orEmpty(), text(node, "title", MAX_TITLE).orEmpty())
        "hover" -> target(node)?.let { InspectorMessage.Hover(it) }
        "pick" -> target(node)?.let { InspectorMessage.Pick(it) }
        "pickCancel" -> InspectorMessage.PickCancel
        "annotationClick" -> idOf(node)?.let { InspectorMessage.AnnotationClick(it) }
        "stack" -> stack(node)
        "inspect" -> target(node)?.let { InspectorMessage.Inspect(text(node, "reason", MAX_VALUE).orEmpty(), it) }
        "annotationHover" -> idOf(node)?.let { InspectorMessage.AnnotationHover(it, rect(node, "rect")) }
        "annotationLeave" -> InspectorMessage.AnnotationLeave
        "editing" -> InspectorMessage.Editing(flag(node, "on"))
        "shapeAnchored" -> shapeAnchored(node, limits)
        "selection" -> selection(node, limits)
        "captureBoxes" -> captureBoxes(node, limits)
        "markHit" -> InspectorMessage.MarkHit(uuid(node), node.get("id")?.takeIf { !it.isNull }?.let { itemId(it) })
        "marksIntersect" -> InspectorMessage.MarksIntersect(uuid(node), list(node, "ids", MAX_MARK_IDS, objects = false).map { itemId(it) })
        "markBoxes" -> InspectorMessage.MarkBoxes(
            uuid(node), list(node, "boxes", MAX_MARK_IDS).map { InspectorMessage.MarkBox(itemId(it.get("id")), Rect(number(it, "x"), number(it, "y"), number(it, "w"), number(it, "h"))) },
        )
        "selectionBox" -> InspectorMessage.SelectionBox(uuid(node), rect(node, "box"))
        "moduleError" -> InspectorMessage.ModuleError(text(node, "module", MAX_VALUE).orEmpty(), text(node, "message", MAX_VALUE).orEmpty())
        else -> null
    }

    private fun shapeAnchored(node: JsonNode, limits: AnnotationLimits): InspectorMessage.ShapeAnchored {
        val reqId = uuid(node)
        val hits = node.get("hits")?.takeIf { !it.isNull }?.let { list(node, "hits", MAX_MARK_IDS, objects = false).map { id -> itemId(id) } }
        val s = obj(node, "shape") ?: return InspectorMessage.ShapeAnchored(reqId, null, hits)
        val type = (token(s, "type", MAX_VALUE) ?: error("missing type")).lowercase()   // the page names it upper case
        require(type in SHAPE_TYPES)
        val width = number(s, "width")
        require(width in 0.0..MAX_SHAPE_WIDTH)
        return InspectorMessage.ShapeAnchored(
            reqId,
            ShapeTarget(
                type, points(s, "rel", limits.maxPoints(), limits.maxRel()), points(s, "doc", limits.maxPoints()), width,
                targetOf(obj(s, "anchor") ?: error("missing anchor")) ?: error("bad anchor"),
                targets(s, "covers", limits.maxCovers()),
            ),
            hits,
        )
    }

    private fun selection(node: JsonNode, limits: AnnotationLimits): InspectorMessage.Selection {
        val elements = targets(node, "elements", limits.maxTargets())
        val count = node.get("count")
        require(count != null && count.isIntegralNumber)
        val container = node.get("container")?.takeIf { !it.isNull }?.let { targetOf(it) ?: error("bad container") }
        val dropped = node.get("dropped")?.takeIf { it.isIntegralNumber }?.asInt()?.coerceIn(0, MAX_SIMILAR) ?: 0
        return InspectorMessage.Selection(elements, count.asInt().coerceIn(0, MAX_SIMILAR), flag(node, "capped"), rect(node, "bbox"), container, dropped)
    }

    private fun captureBoxes(node: JsonNode, limits: AnnotationLimits): InspectorMessage.CaptureBoxes {
        val reqId = uuid(node)
        val targets = list(node, "targets", limits.maxTargets()).map {
            val n = it.get("number")
            require(n != null && n.isIntegralNumber)
            InspectorMessage.BoxTarget(Rect(number(it, "x"), number(it, "y"), number(it, "w"), number(it, "h")), n.asInt().coerceIn(0, limits.maxTargets()))
        }
        return InspectorMessage.CaptureBoxes(reqId, targets)
    }

    private fun list(node: JsonNode, name: String, max: Int, objects: Boolean = true): List<JsonNode> {
        val v = node.get(name)
        require(v != null && v.isArray && v.size() <= max)
        return v.asIterable().onEach { require(!objects || it.isObject) }.toList()
    }

    /** The request id of a mark query is the UUID this app issued; anything else is not an answer. */
    private fun uuid(node: JsonNode): String = (token(node, "reqId", MAX_VALUE) ?: error("missing reqId")).also { java.util.UUID.fromString(it) }

    /** Item ids reach the page as the decimal strings of the pins, so they come back as strings; a number is taken too. */
    private fun itemId(v: JsonNode?): Long {
        require(v != null)
        val id = when {
            v.isIntegralNumber -> v.asLong()
            v.isString && v.asString().length <= MAX_ID_DIGITS && v.asString().all { it in '0'..'9' } && v.asString().isNotEmpty() -> v.asString().toLong()
            else -> throw IllegalArgumentException("bad item id")
        }
        require(id > 0)
        return id
    }

    /** [bound] clamps the coordinates (relative ones are fractions of the anchor box). */
    private fun points(node: JsonNode, name: String, max: Int, bound: Double = MAX_COORDINATE): List<ShapePoint> {
        val v = node.get(name)
        require(v != null && v.isArray && v.size() <= max)
        return v.asIterable().map { ShapePoint(number(it, "x").coerceIn(-bound, bound), number(it, "y").coerceIn(-bound, bound)) }
    }

    /** More than [max] entries rejects the message: a page that over-reports is not trusted. */
    private fun targets(node: JsonNode, name: String, max: Int): List<ElementTarget> {
        val v = node.get(name)
        if (v == null || v.isNull) return emptyList()
        require(v.isArray && v.size() <= max)
        return v.asIterable().map { targetOf(it) ?: error("bad anchor") }
    }

    private fun stack(node: JsonNode): InspectorMessage.Stack {
        val list = node.get("items")
        require(list != null && list.isArray)
        return InspectorMessage.Stack(number(node, "x"), number(node, "y"), list.take(MAX_STACK).map(::liteTarget))
    }

    private fun liteTarget(item: JsonNode): LiteTarget {
        require(item.isObject)
        return LiteTarget(
            selector = token(item, "selector", MAX_SELECTOR) ?: error("missing selector"),
            tag = token(item, "tag", MAX_VALUE).orEmpty(),
            id = token(item, "id", MAX_VALUE).orEmpty(),
            stableClasses = strings(item, "stableClasses"),
            rect = rect(item, "rect"),
        )
    }

    private fun contrast(t: JsonNode): ContrastReading? {
        val c = obj(t, "contrast") ?: return null
        return ContrastReading(number(c, "ratio"), text(c, "fg", MAX_VALUE).orEmpty(), text(c, "bg", MAX_VALUE).orEmpty(), flag(c, "large"), flag(c, "aa"), flag(c, "aaa"))
    }

    private fun flag(node: JsonNode, name: String): Boolean {
        val v = node.get(name)
        require(v != null && v.isBoolean)
        return v.asBoolean()
    }

    private fun similarCount(t: JsonNode): Int {
        val v = t.get("similarCount")
        if (v == null || v.isNull) return 0
        require(v.isIntegralNumber)
        return v.asInt().coerceIn(0, MAX_SIMILAR)
    }

    private fun idOf(node: JsonNode): String? {
        val id = node.get("id") ?: return null
        return when {
            id.isString -> id.asString().take(MAX_VALUE).also(::requireNoControl)
            id.isIntegralNumber -> id.asLong().toString()
            else -> null
        }
    }

    private fun target(message: JsonNode): ElementTarget? = targetOf(message.get("target") ?: return null)

    private fun targetOf(t: JsonNode): ElementTarget? {
        if (!t.isObject) return null
        val selector = token(t, "selector", MAX_SELECTOR) ?: return null
        return ElementTarget(
            selector = selector,
            xpath = token(t, "xpath", MAX_SELECTOR).orEmpty(),
            tag = token(t, "tag", MAX_VALUE).orEmpty(),
            id = token(t, "id", MAX_VALUE).orEmpty(),
            classes = strings(t, "classes"),
            text = flat(t, "text", MAX_TEXT).orEmpty(),
            outerHtml = flat(t, "outerHtml", MAX_HTML).orEmpty(),
            rect = rect(t, "rect"),
            viewportRect = rect(t, "viewportRect"),
            computed = computed(t),
            box = box(t),
            sourceHint = sourceHint(t),
            frame = flat(t, "frame", MAX_VALUE),
            pageUrl = flat(t, "pageUrl", MAX_URL),
            contrast = contrast(t),
            similarCount = similarCount(t),
            stableClasses = strings(t, "stableClasses"),
        )
    }

    /** Missing or null gives null; a present value of another type rejects the whole message. */
    private fun text(node: JsonNode, name: String, max: Int): String? {
        val v = node.get(name)
        if (v == null || v.isNull) return null
        require(v.isString)
        return v.asString().take(max)
    }

    /** Selectors, ids and class names end up on the clipboard and in scripts, so a control or format character (a newline, a bidi mark, a zero-width space) rejects the message. */
    private fun token(node: JsonNode, name: String, max: Int): String? = text(node, name, max)?.also(::requireNoControl)

    /** Free text (visible text, markup, urls) keeps the message but turns every control or format character into a space, so a page cannot smuggle line breaks into a prompt. */
    private fun flat(node: JsonNode, name: String, max: Int): String? = text(node, name, max)?.map { if (isControl(it)) ' ' else it }?.joinToString("")

    private fun isControl(c: Char) = c.isISOControl() || c.category == CharCategory.FORMAT || c == '\u2028' || c == '\u2029'

    private fun requireNoControl(value: String) = require(value.none(::isControl))

    /** Finite and clamped, so Infinity or a huge value never reaches layout. */
    private fun number(node: JsonNode, name: String): Double {
        val v = node.get(name)
        require(v != null && v.isNumber)
        val d = v.asDouble()
        require(d.isFinite())
        return d.coerceIn(-MAX_COORDINATE, MAX_COORDINATE)
    }

    private fun obj(node: JsonNode, name: String): JsonNode? {
        val v = node.get(name)
        if (v == null || v.isNull) return null
        require(v.isObject)
        return v
    }

    private fun strings(t: JsonNode, name: String): List<String> {
        val v = t.get(name)
        if (v == null || v.isNull) return emptyList()
        require(v.isArray)
        return v.take(MAX_CLASSES).map { require(it.isString); it.asString().take(MAX_VALUE).also(::requireNoControl) }
    }

    private fun rect(t: JsonNode, name: String): Rect? =
        obj(t, name)?.let { Rect(number(it, "x"), number(it, "y"), number(it, "w"), number(it, "h")) }

    private fun computed(t: JsonNode): Map<String, String> {
        val c = obj(t, "computed") ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        for ((key, value) in c.properties()) {
            if (result.size >= MAX_COMPUTED) break
            require(value.isString || value.isNumber)
            result[key.take(MAX_VALUE)] = value.asString().take(MAX_VALUE)
        }
        return result
    }

    private fun edges(box: JsonNode, name: String): BoxEdges {
        val e = obj(box, name) ?: error("missing $name")
        return BoxEdges(number(e, "t"), number(e, "r"), number(e, "b"), number(e, "l"))
    }

    private fun box(t: JsonNode): BoxModel? {
        val b = obj(t, "box") ?: return null
        val content = obj(b, "content") ?: error("missing content")
        return BoxModel(edges(b, "margin"), edges(b, "border"), edges(b, "padding"), number(content, "w"), number(content, "h"))
    }

    private fun sourceHint(t: JsonNode): SourceHint? {
        val s = obj(t, "sourceHint") ?: return null
        val line = s.get("line")?.takeIf { !it.isNull }
        require(line == null || line.isIntegralNumber)
        return SourceHint(text(s, "component", MAX_VALUE), text(s, "file", MAX_URL), line?.asInt())
    }
}
