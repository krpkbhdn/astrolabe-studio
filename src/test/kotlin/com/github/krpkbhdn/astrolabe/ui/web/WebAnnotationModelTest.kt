package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.WebShape
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Test

class WebAnnotationModelTest {
    private companion object { const val CAP = 512 }

    private val bounds = GestureRect(0f, 0f, 800f, 600f)

    private fun target(selector: String = "div.card", rect: Rect? = Rect(100.0, 200.0, 50.0, 40.0)) = ElementTarget(
        selector, "/div", "div", "", emptyList(), "", "", rect, null, emptyMap(), null, null, null, null,
    )

    private fun p(x: Double, y: Double) = WebShape.Point(x, y)

    private fun anchor() = com.github.krpkbhdn.astrolabe.web.ElementAnchor("div", "/div", "div", null, null, "", "", "", emptyMap())

    @Test
    fun clickStaysAClickUntilThePointerTravelsFourPixelsAndThenStaysADrag() {
        val draft = GestureDraft(WebTool.RECT, GesturePoint(10f, 10f))
        assertThat(draft.moved(GesturePoint(12f, 12f), false).dragged).isFalse()
        val dragged = draft.moved(GesturePoint(30f, 10f), false)
        assertThat(dragged.dragged).isTrue()
        assertThat(dragged.moved(GesturePoint(10f, 10f), false).dragged).isTrue()
    }

    @Test
    fun rectPointsAreTwoCornersSquaredByShiftAndClamped() {
        val draft = GestureDraft(WebTool.RECT, GesturePoint(100f, 100f)).moved(GesturePoint(180f, 120f), true)
        assertThat(draft.points(bounds, CAP)).containsExactly(GesturePoint(100f, 100f), GesturePoint(180f, 180f))
        val outside = GestureDraft(WebTool.RECT, GesturePoint(700f, 500f)).moved(GesturePoint(900f, 700f), false)
        assertThat(outside.points(bounds, CAP)).containsExactly(GesturePoint(700f, 500f), GesturePoint(800f, 600f))
    }

    @Test
    fun arrowPointsSnapToFortyFiveDegreesWithShift() {
        val draft = GestureDraft(WebTool.ARROW, GesturePoint(100f, 100f)).moved(GesturePoint(200f, 110f), true)
        val (tail, head) = draft.points(bounds, CAP)
        assertThat(tail).isEqualTo(GesturePoint(100f, 100f))
        assertThat(head.y).isCloseTo(100f, offset(0.01f))
        assertThat(head.x).isGreaterThan(190f)
    }

    @Test
    fun penStrokeCollapsesAStraightRunAndMarqueeNormalisesAReverseDrag() {
        var draft = GestureDraft(WebTool.PEN, GesturePoint(0f, 0f), stroke = StrokeDraft(GesturePoint(0f, 0f)))
        for (x in 10..100 step 10) draft = draft.moved(GesturePoint(x.toFloat(), 0f), false)
        assertThat(draft.points(bounds, CAP)).containsExactly(GesturePoint(0f, 0f), GesturePoint(100f, 0f))
        val reverse = GestureDraft(WebTool.SELECT, GesturePoint(50f, 60f)).moved(GesturePoint(10f, 20f), false)
        assertThat(reverse.marquee()).isEqualTo(Rect(10.0, 20.0, 40.0, 40.0))
    }

    @Test
    fun aRequestIsAwaitedUntilAnchoredAndStaysPaintedUntilSettled() {
        val request = AnchorRequest(WebShape.Type.RECT, listOf(GesturePoint(1f, 1f), GesturePoint(5f, 5f)), 3.0)
        val pending = PendingDrawing().requested("d1", request).requested("d2", request)
        assertThat(pending.size).isEqualTo(2)
        assertThat(pending.anchored("other")).isSameAs(pending)
        assertThat(pending.settled("other")).isSameAs(pending)
        val anchored = pending.anchored("d1")
        assertThat(anchored.awaiting("d1")).isFalse()
        assertThat(anchored.awaiting("d2")).isTrue()
        assertThat(anchored.requests.keys).containsExactly("d1", "d2")
        val settled = anchored.settled("d1").settled("d2")
        assertThat(settled.isEmpty).isTrue()
        assertThat(settled.placing).isEmpty()
    }

    @Test
    fun theShapeKeepsThePagesRelativePoints() {
        val root = target("html", Rect(0.0, 0.0, 1000.0, 2000.0))
        val doc = listOf(ShapePoint(100.0, 400.0), ShapePoint(300.0, 800.0))
        val answer = ShapeTarget("RECT", listOf(ShapePoint(0.1, 0.2), ShapePoint(5.0, -5.0)), doc, 3.0, root, emptyList())
        val shape = answer.toShape()!!
        assertThat(shape.type()).isEqualTo(WebShape.Type.RECT)
        assertThat(shape.rel()).containsExactly(p(0.1, 0.2), p(5.0, -5.0))
        assertThat(ShapeTarget("RECT", emptyList(), doc, 3.0, root, emptyList()).toShape()!!.rel()).isEmpty()
        assertThat(ShapeTarget("blob", emptyList(), emptyList(), 3.0, root, emptyList()).toShape()).isNull()
    }

    @Test
    fun aSelectionAnchorsToItsContainerAndFallsBackToTheFirstElement() {
        val parent = target("section")
        val first = target("li.a")
        assertThat(SelectionInfo(listOf(first), 1, container = parent).anchor).isSameAs(parent)
        assertThat(SelectionInfo(listOf(first), 1).anchor).isSameAs(first)
    }

    private fun boxes(targets: List<InspectorMessage.BoxTarget> = emptyList()) = InspectorMessage.CaptureBoxes("r", targets)

    @Test
    fun captureRegionIsTheUnionWithMarginAndClamped() {
        val targets = listOf(InspectorMessage.BoxTarget(Rect(100.0, 100.0, 50.0, 40.0), 1), InspectorMessage.BoxTarget(Rect(300.0, 200.0, 100.0, 60.0), 2))
        val region = AnnotatedCapture.region(AnnotatedCapture.boxes(boxes(targets)), 800, 600)!!
        assertThat(region).isEqualTo(CssRect(52.0, 52.0, 396.0, 256.0))
        assertThat(AnnotatedCapture.region(listOf(CssRect(10.0, 10.0, 20.0, 20.0)), 100, 100)).isEqualTo(CssRect(0.0, 0.0, 78.0, 78.0))
    }

    @Test
    fun boxesMeasuredAtAnotherScrollAreMovedByTheDifference() {
        val moved = AnnotatedCapture.shifted(boxes(listOf(InspectorMessage.BoxTarget(Rect(100.0, 100.0, 50.0, 40.0), 1))), 5.0, -30.0)
        assertThat(moved.targets.single().rect).isEqualTo(Rect(105.0, 70.0, 50.0, 40.0))
        assertThat(moved.targets.single().number).isEqualTo(1)
    }

    @Test
    fun aPenDragOfTwentyThousandMovesPreviewsTheWholeStrokeEachTime() {
        val wide = GestureRect(0f, 0f, 100_000f, 1_000f)
        var draft = GestureDraft(WebTool.PEN, GesturePoint(0f, 0f), stroke = StrokeDraft(GesturePoint(0f, 0f)))
        for (x in 1..20_000) {
            draft = draft.moved(GesturePoint(x * 3f, (x % 7).toFloat()), false)
            assertThat(draft.preview(wide).size).isEqualTo(x + 1)   // a copy or simplify per move would change or shrink this
        }
    }

    @Test
    fun captureRegionIsNullWhenNothingIsInView() {
        assertThat(AnnotatedCapture.region(emptyList(), 800, 600)).isNull()
        assertThat(AnnotatedCapture.region(listOf(CssRect(0.0, 5000.0, 10.0, 10.0)), 800, 600)).isNull()
    }

    @Test
    fun drawnTargetsKeepTheirNumbers() {
        val drawn = AnnotatedCapture.drawn(boxes(listOf(InspectorMessage.BoxTarget(Rect(5.0, 5.0, 10.0, 10.0), 3))))
        assertThat(drawn).hasSize(1)
        assertThat(drawn[0].number()).isEqualTo(3)
    }
}
