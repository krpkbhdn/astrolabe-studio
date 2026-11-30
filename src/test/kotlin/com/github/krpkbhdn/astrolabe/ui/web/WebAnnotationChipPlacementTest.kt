package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.github.krpkbhdn.astrolabe.web.WebShape
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebAnnotationChipPlacementTest {
    private val canvas = Size(800f, 600f)
    private val chip = Size(200f, 24f)
    private val palette = Rect(250f, 520f, 550f, 580f)

    private fun place(mark: Rect, keepOut: Rect? = palette) = ChipPlacement.place(mark, canvas, chip, keepOut, 6f)

    @Test
    fun sitsJustBelowTheMarkLeftAligned() {
        assertThat(place(Rect(100f, 100f, 300f, 200f))).isEqualTo(Offset(100f, 206f))
    }

    @Test
    fun flipsAboveWhenThereIsNoRoomBelow() {
        // below would run into the palette
        assertThat(place(Rect(100f, 480f, 300f, 515f))).isEqualTo(Offset(100f, 450f))
    }

    @Test
    fun clampsIntoTheCanvasHorizontally() {
        assertThat(place(Rect(700f, 100f, 790f, 150f))!!.x).isEqualTo(600f)
        assertThat(place(Rect(-50f, 100f, 40f, 150f))!!.x).isEqualTo(0f)
    }

    @Test
    fun staysInsideTheCanvasAndClearOfThePaletteWheneverItCanBeClearOfTheMark() {
        listOf(Rect(300f, 10f, 500f, 515f), Rect(0f, 0f, 800f, 600f), Rect(260f, 400f, 540f, 519f), Rect(10f, 540f, 790f, 590f)).forEach { mark ->
            val placed = Rect(place(mark)!!, chip)
            assertThat(placed.left).isBetween(0f, 600f)
            assertThat(placed.top).isBetween(0f, 576f)
            if (!placed.overlaps(mark)) assertThat(placed.overlaps(palette)).isFalse()
        }
    }

    @Test
    fun visibleOnlyWhileAnyPartOfTheMarkIsOnTheCanvas() {
        assertThat(ChipPlacement.visible(Rect(100f, 100f, 300f, 200f), canvas)).isTrue()
        assertThat(ChipPlacement.visible(Rect(790f, 590f, 900f, 700f), canvas)).isTrue()
        assertThat(ChipPlacement.visible(Rect(100f, -300f, 300f, -10f), canvas)).isFalse()
        assertThat(ChipPlacement.visible(Rect(900f, 100f, 1000f, 200f), canvas)).isFalse()
    }

    @Test
    fun goesBesideAMarkThatFillsTheHeight() {
        val mark = Rect(300f, 0f, 400f, 600f)
        assertThat(Rect(place(mark)!!, chip).overlaps(mark)).isFalse()
    }

    @Test
    fun hidesWhileTheMarkIsOutOfView() {
        assertThat(place(Rect(100f, -300f, 300f, -10f))).isNull()
        assertThat(place(Rect(100f, 700f, 300f, 900f))).isNull()
    }

    @Test
    fun aMarkAsBigAsTheCanvasGetsTheChipOnItsOwnTopLeftAndNotNextToThePalette() {
        val mark = Rect(0f, 0f, 800f, 600f)
        assertThat(place(mark)).isEqualTo(Offset(6f, 6f))
    }

    @Test
    fun everyKindOfMarkGetsAVisiblePlacementWhateverItsSizeOrPosition() {
        val marks = mapOf(
            "freehand" to MarkBounds.of(WebShape.Type.FREEHAND, listOf(GesturePoint(100f, 100f), GesturePoint(160f, 130f), GesturePoint(120f, 180f)), 3.0)!!,
            "rect" to MarkBounds.of(WebShape.Type.RECT, listOf(GesturePoint(10f, 10f), GesturePoint(790f, 590f)), 3.0)!!,
            "ellipse" to MarkBounds.of(WebShape.Type.ELLIPSE, listOf(GesturePoint(0f, 0f), GesturePoint(500f, 560f)), 3.0)!!,
            "arrow" to MarkBounds.of(WebShape.Type.ARROW, listOf(GesturePoint(5f, 590f), GesturePoint(795f, 10f)), 3.0)!!,
            "ring" to MarkBounds.of(WebShape.Type.RING, listOf(GesturePoint(400f, 560f)), 3.0)!!,
            "ring at the corner" to MarkBounds.of(WebShape.Type.RING, listOf(GesturePoint(0f, 0f)), 3.0)!!,
            "ring on the palette" to MarkBounds.of(WebShape.Type.RING, listOf(GesturePoint(400f, 540f)), 3.0)!!,
        ).mapValues { (_, r) -> Rect(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat()) }
        marks.forEach { (name, mark) ->
            val at = place(mark)
            assertThat(at).describedAs(name).isNotNull()
            assertInsideCanvasAndClear(mark, canvas, chip, palette)
        }
    }

    @Test
    fun aMarkInTheMiddleOfAWideCanvasKeepsTheChipBesideItWhenAboveAndBelowAreTaken() {
        val mark = Rect(250f, 10f, 550f, 515f)
        val placed = Rect(place(mark)!!, chip)
        assertThat(placed.overlaps(mark)).isFalse()
        assertThat(placed.overlaps(palette)).isFalse()
    }

    private fun assertInsideCanvasAndClear(mark: Rect, canvas: Size, chip: Size, keepOut: Rect?) {
        val at = ChipPlacement.place(mark, canvas, chip, keepOut, 6f)!!
        val placed = Rect(at, chip)
        assertThat(placed.left).isGreaterThanOrEqualTo(0f)
        assertThat(placed.top).isGreaterThanOrEqualTo(0f)
        assertThat(placed.right).isLessThanOrEqualTo(canvas.width)
        assertThat(placed.bottom).isLessThanOrEqualTo(canvas.height)
        if (keepOut != null) assertThat(placed.overlaps(keepOut)).isFalse()
    }

    @Test
    fun markAtEachCanvasCornerStaysInsideAndClearOfTheMark() {
        listOf(Rect(0f, 0f, 40f, 30f), Rect(760f, 0f, 800f, 30f), Rect(0f, 570f, 40f, 600f), Rect(760f, 570f, 800f, 600f)).forEach { mark ->
            assertInsideCanvasAndClear(mark, canvas, chip, null)
            assertThat(Rect(place(mark, null)!!, chip).overlaps(mark)).isFalse()
        }
    }

    @Test
    fun aHugeMarkNeverPlacesTheChipOutsideTheCanvas() {
        val placed = Rect(place(Rect(-5000f, -5000f, 5000f, 5000f))!!, chip)
        assertThat(placed.left).isBetween(0f, 600f)
        assertThat(placed.top).isBetween(0f, 576f)
        assertThat(placed.right).isLessThanOrEqualTo(800f)
        assertThat(placed.bottom).isLessThanOrEqualTo(600f)
    }

    @Test
    fun aMarkOverThePaletteKeepsTheChipOffThePalette() {
        assertInsideCanvasAndClear(Rect(300f, 530f, 500f, 570f), canvas, chip, palette)
        assertInsideCanvasAndClear(Rect(260f, 400f, 540f, 510f), canvas, chip, palette)
    }

    @Test
    fun aCanvasSmallerThanTheChipStillGivesANonNegativeOrigin() {
        val at = ChipPlacement.place(Rect(1f, 1f, 5f, 5f), Size(100f, 10f), chip, null, 6f)!!
        assertThat(at.x).isGreaterThanOrEqualTo(0f)
        assertThat(at.y).isGreaterThanOrEqualTo(0f)
    }

    @Test
    fun aMarkTouchingTheCanvasEdgeFromOutsideIsHidden() {
        assertThat(place(Rect(100f, -50f, 300f, 0f))).isNull()
    }

    @Test
    fun usesTheMeasuredChipHeightSoATallerChipFlipsAbove() {
        val mark = Rect(100f, 100f, 300f, 200f)
        assertThat(ChipPlacement.place(mark, Size(800f, 260f), Size(200f, 24f), null, 6f)).isEqualTo(Offset(100f, 206f))
        assertThat(ChipPlacement.place(mark, Size(800f, 260f), Size(200f, 70f), null, 6f)).isEqualTo(Offset(100f, 24f))
    }
}
