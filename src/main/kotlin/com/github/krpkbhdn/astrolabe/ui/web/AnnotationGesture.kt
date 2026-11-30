package com.github.krpkbhdn.astrolabe.ui.web

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Viewport-pixel point of an annotation gesture (Compose-free). */
data class GesturePoint(val x: Float, val y: Float)

/** Axis-aligned box in viewport px; [width]/[height] are never negative. */
data class GestureRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

data class GestureArrow(val tail: GesturePoint, val head: GesturePoint)

object AnnotationGesture {
    const val CLICK_TRAVEL_PX = 4f
    const val MIN_POINT_SPACING_PX = 2f
    const val MAX_STROKE_POINTS = 512
    private const val SNAP_STEP = Math.PI / 4

    /** True when the pointer moved less than [CLICK_TRAVEL_PX] (straight-line distance), i.e. the gesture is a click. */
    fun isClick(start: GesturePoint, end: GesturePoint): Boolean = distance(start, end) < CLICK_TRAVEL_PX

    /** Bounding box of the drag; [constrainSquare] makes it a square with the longer side, growing in the drag direction. */
    fun rectFromDrag(start: GesturePoint, end: GesturePoint, constrainSquare: Boolean): GestureRect {
        val (dx, dy) = constrained(start, end, constrainSquare)
        val x2 = start.x + dx
        val y2 = start.y + dy
        return GestureRect(min(start.x, x2), min(start.y, y2), max(start.x, x2), max(start.y, y2))
    }

    /** Same box as [rectFromDrag]; the ellipse is inscribed in it, [constrainCircle] makes it a circle. */
    fun ellipseFromDrag(start: GesturePoint, end: GesturePoint, constrainCircle: Boolean): GestureRect =
        rectFromDrag(start, end, constrainCircle)

    /** Arrow from [tail] to [head]; [snap45] rounds the angle to a multiple of 45 degrees keeping the length. */
    fun arrowFromDrag(tail: GesturePoint, head: GesturePoint, snap45: Boolean): GestureArrow {
        if (!snap45) return GestureArrow(tail, head)
        val dx = head.x - tail.x
        val dy = head.y - tail.y
        val length = hypot(dx, dy)
        if (length == 0f) return GestureArrow(tail, head)
        val angle = (atan2(dy, dx) / SNAP_STEP).roundToInt() * SNAP_STEP
        return GestureArrow(tail, GesturePoint(tail.x + (length * cos(angle)).toFloat(), tail.y + (length * sin(angle)).toFloat()))
    }

    fun clamp(point: GesturePoint, bounds: GestureRect): GesturePoint =
        GesturePoint(point.x.coerceIn(bounds.left, bounds.right), point.y.coerceIn(bounds.top, bounds.bottom))

    fun clamp(rect: GestureRect, bounds: GestureRect): GestureRect {
        val a = clamp(GesturePoint(rect.left, rect.top), bounds)
        val b = clamp(GesturePoint(rect.right, rect.bottom), bounds)
        return GestureRect(a.x, a.y, b.x, b.y)
    }

    /** Ramer-Douglas-Peucker; keeps both endpoints, a straight run collapses to 2 points, the result never exceeds [MAX_STROKE_POINTS]. */
    fun simplify(points: List<GesturePoint>, epsilon: Float): List<GesturePoint> {
        if (points.size < 3) return points
        var eps = epsilon.coerceAtLeast(0f)
        var result = rdp(points, eps)
        // Widen the tolerance until the cap holds; each pass only drops points, so it terminates.
        while (result.size > MAX_STROKE_POINTS) {
            eps = if (eps == 0f) 0.5f else eps * 1.5f
            result = rdp(points, eps)
        }
        return result
    }

    private fun constrained(start: GesturePoint, end: GesturePoint, equalSides: Boolean): Pair<Float, Float> {
        val dx = end.x - start.x
        val dy = end.y - start.y
        if (!equalSides) return dx to dy
        val side = max(abs(dx), abs(dy))
        return (if (dx < 0) -side else side) to (if (dy < 0) -side else side)
    }

    private fun distance(a: GesturePoint, b: GesturePoint) = hypot(b.x - a.x, b.y - a.y)

    private fun rdp(points: List<GesturePoint>, epsilon: Float): List<GesturePoint> {
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        val pending = ArrayDeque<IntRange>().apply { add(0..points.lastIndex) }
        while (pending.isNotEmpty()) {
            val range = pending.removeLast()
            var far = -1
            var farDistance = epsilon
            for (i in range.first + 1 until range.last) {
                val d = segmentDistance(points[i], points[range.first], points[range.last])
                if (d > farDistance) {
                    far = i
                    farDistance = d
                }
            }
            if (far >= 0) {
                keep[far] = true
                pending.add(range.first..far)
                pending.add(far..range.last)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    private fun segmentDistance(p: GesturePoint, a: GesturePoint, b: GesturePoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0f) return distance(p, a)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
        return distance(p, GesturePoint(a.x + t * dx, a.y + t * dy))
    }
}

/** The first [size] items of an append-only list; unlike subList it survives later appends to the backing list. */
private class BoundedView<T>(private val backing: List<T>, override val size: Int) : AbstractList<T>() {
    override fun get(index: Int): T {
        if (index !in 0 until size) throw IndexOutOfBoundsException("index $index, size $size")
        return backing[index]
    }
}

/** Freehand points of a pen stroke; a point closer than [AnnotationGesture.MIN_POINT_SPACING_PX] to the last kept one is dropped. */
class StrokeDraft private constructor(private val backing: ArrayList<GesturePoint>, private val size: Int) {
    constructor(first: GesturePoint) : this(arrayListOf(first), 1)

    /** A read-only view of this stroke's points; later [add]s to a newer draft never show in it. */
    val points: List<GesturePoint> get() = BoundedView(backing, size)

    /** O(1) amortised: the newest draft appends to the shared list, an older one (a branch) copies first. */
    fun add(point: GesturePoint): StrokeDraft {
        val last = backing[size - 1]
        if (hypot(point.x - last.x, point.y - last.y) < AnnotationGesture.MIN_POINT_SPACING_PX) return this
        val list = if (backing.size == size) backing else ArrayList(backing.subList(0, size))
        list.add(point)
        return StrokeDraft(list, size + 1)
    }

    fun simplified(epsilon: Float): List<GesturePoint> = AnnotationGesture.simplify(points, epsilon)
}
