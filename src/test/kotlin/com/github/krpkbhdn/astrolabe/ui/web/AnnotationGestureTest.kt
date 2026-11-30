package com.github.krpkbhdn.astrolabe.ui.web

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test

class AnnotationGestureTest {
    private fun p(x: Float, y: Float) = GesturePoint(x, y)

    @Test
    fun `travel under 4px is a click`() {
        assertThat(AnnotationGesture.isClick(p(10f, 10f), p(12f, 12f))).isTrue()
        assertThat(AnnotationGesture.isClick(p(10f, 10f), p(14f, 10f))).isFalse()
    }

    @Test
    fun `rect is the bounding box in any drag direction`() {
        assertThat(AnnotationGesture.rectFromDrag(p(50f, 40f), p(10f, 20f), false)).isEqualTo(GestureRect(10f, 20f, 50f, 40f))
    }

    @Test
    fun `constrained rect is a square with the longer side toward the drag`() {
        assertThat(AnnotationGesture.rectFromDrag(p(10f, 10f), p(50f, 20f), true)).isEqualTo(GestureRect(10f, 10f, 50f, 50f))
        assertThat(AnnotationGesture.rectFromDrag(p(10f, 10f), p(-10f, 20f), true)).isEqualTo(GestureRect(-10f, 10f, 10f, 30f))
        assertThat(AnnotationGesture.ellipseFromDrag(p(0f, 0f), p(30f, 10f), true)).isEqualTo(GestureRect(0f, 0f, 30f, 30f))
        assertThat(AnnotationGesture.ellipseFromDrag(p(0f, 0f), p(30f, 10f), false)).isEqualTo(GestureRect(0f, 0f, 30f, 10f))
    }

    @Test
    fun `arrow snaps to 45 degree multiples and keeps its length`() {
        val horizontal = AnnotationGesture.arrowFromDrag(p(0f, 0f), p(100f, 10f), true)
        assertThat(horizontal.head.x.toDouble()).isCloseTo(100.4988, within(0.01))
        assertThat(horizontal.head.y.toDouble()).isCloseTo(0.0, within(1e-3))
        val diagonal = AnnotationGesture.arrowFromDrag(p(0f, 0f), p(60f, 50f), true)
        assertThat(diagonal.head.x).isCloseTo(diagonal.head.y, within(1e-3f))
        assertThat(AnnotationGesture.arrowFromDrag(p(0f, 0f), p(60f, 50f), false).head).isEqualTo(p(60f, 50f))
        assertThat(AnnotationGesture.arrowFromDrag(p(5f, 5f), p(5f, 5f), true).head).isEqualTo(p(5f, 5f))
    }

    @Test
    fun `clamp keeps points and rects inside the viewport`() {
        val bounds = GestureRect(0f, 0f, 100f, 50f)
        assertThat(AnnotationGesture.clamp(p(-5f, 70f), bounds)).isEqualTo(p(0f, 50f))
        assertThat(AnnotationGesture.clamp(GestureRect(-10f, 10f, 120f, 60f), bounds)).isEqualTo(GestureRect(0f, 10f, 100f, 50f))
    }

    @Test
    fun `stroke drops points closer than the minimum spacing`() {
        val stroke = StrokeDraft(p(0f, 0f)).add(p(1f, 0f)).add(p(3f, 0f)).add(p(4f, 0f))
        assertThat(stroke.points).containsExactly(p(0f, 0f), p(3f, 0f))
    }

    @Test
    fun `an older stroke draft keeps its points when a newer one grows and a branch copies`() {
        val base = StrokeDraft(p(0f, 0f)).add(p(10f, 0f))
        val grown = base.add(p(20f, 0f))
        val branch = base.add(p(0f, 30f))
        assertThat(base.points).containsExactly(p(0f, 0f), p(10f, 0f))
        assertThat(grown.points).containsExactly(p(0f, 0f), p(10f, 0f), p(20f, 0f))
        assertThat(branch.points).containsExactly(p(0f, 0f), p(10f, 0f), p(0f, 30f))
    }

    @Test
    fun `a long stroke grows without copying the points kept so far`() {
        var stroke = StrokeDraft(p(0f, 0f))
        val first = stroke.points
        for (x in 1..20_000) stroke = stroke.add(p(x * 3f, 0f))
        assertThat(stroke.points).hasSize(20_001)
        assertThat(first).hasSize(1)
    }

    @Test
    fun `a straight line simplifies to its two endpoints`() {
        var stroke = StrokeDraft(p(0f, 0f))
        for (x in 1..100) stroke = stroke.add(p(x * 3f, x * 3f))
        assertThat(stroke.simplified(1f)).containsExactly(p(0f, 0f), p(300f, 300f))
    }

    @Test
    fun `simplify keeps a corner and both endpoints`() {
        val line = listOf(p(0f, 0f), p(50f, 0f), p(100f, 0f), p(100f, 50f), p(100f, 100f))
        assertThat(AnnotationGesture.simplify(line, 1f)).containsExactly(p(0f, 0f), p(100f, 0f), p(100f, 100f))
    }

    @Test
    fun `simplify never returns more than 512 points`() {
        val zigzag = (0..3000).map { p(it * 3f, if (it % 2 == 0) 0f else 20f) }
        val result = AnnotationGesture.simplify(zigzag, 0f)
        assertThat(result.size).isLessThanOrEqualTo(AnnotationGesture.MAX_STROKE_POINTS)
        assertThat(result.first()).isEqualTo(zigzag.first())
        assertThat(result.last()).isEqualTo(zigzag.last())
    }
}
