package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import com.github.krpkbhdn.astrolabe.ui.theme.LocalAppColors
import com.github.krpkbhdn.astrolabe.web.WebShape
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val MARK_COLOR = Color(0xFFE61E28)
private const val ARROW_HEAD_STROKES = 5f
private const val ARROW_HEAD_ANGLE = (Math.PI * 5 / 6).toFloat()
private const val DASH_DP = 6f
private const val MARQUEE_STROKE_DP = 1f

/** Paints the mark being dragged and the marks still waiting for the page's answer, so drawing never waits for the page; anchored marks are the page's. */
@Composable
internal fun WebAnnotationOverlay(annotations: AnnotationState, viewport: PageViewport, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    val accent = LocalAppColors.current.accent
    Canvas(modifier.fillMaxSize()) {
        // state is read here, in the draw phase only: a pointer move redraws this canvas and recomposes nothing
        val gesture = annotations.gesture
        val waiting = (annotations.drawing.requests.values + annotations.afterglow).filter { it.type != WebShape.Type.RING }
        if (gesture == null && waiting.isEmpty()) return@Canvas
        val toPx = { p: GesturePoint -> viewport.toCanvas(Offset(p.x, p.y)) * density }
        val pageW = (viewport.widthCss * viewport.scale * density).toFloat()
        val pageH = (viewport.heightCss * viewport.scale * density).toFloat()
        val left = (viewport.offsetX * density).toFloat()
        val top = (viewport.offsetY * density).toFloat()
        clipRect(left, top, left + pageW, top + pageH) {
            val bounds = GestureRect(0f, 0f, viewport.widthCss.toFloat(), viewport.heightCss.toFloat())
            waiting.forEach { drawMark(it.type, it.points.map(toPx), (it.width * viewport.scale * density).toFloat()) }
            gesture?.let {
                if (it.tool == WebTool.SELECT) {
                    if (it.dragged) drawMarquee(it, toPx, accent, density)
                } else {
                    it.tool.shapeType()?.let { type -> drawMark(type, it.preview(bounds).map(toPx), (DRAW_WIDTH_CSS * viewport.scale * density).toFloat()) }
                }
            }
        }
    }
}

private fun DrawScope.drawMarquee(gesture: GestureDraft, toPx: (GesturePoint) -> Offset, color: Color, density: Float) {
    val a = toPx(gesture.start)
    val b = toPx(gesture.end)
    drawRect(
        color, Offset(minOf(a.x, b.x), minOf(a.y, b.y)), Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y)),
        style = Stroke(MARQUEE_STROKE_DP * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH_DP * density, DASH_DP * density))),
    )
}

private fun DrawScope.drawMark(type: WebShape.Type, points: List<Offset>, strokePx: Float) {
    if (points.isEmpty()) return
    val style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val first = points.first()
    val last = points.last()
    when (type) {
        WebShape.Type.FREEHAND -> drawPath(Path().apply { moveTo(first.x, first.y); points.drop(1).forEach { lineTo(it.x, it.y) }; if (points.size == 1) lineTo(first.x, first.y) }, MARK_COLOR, style = style)
        WebShape.Type.RECT -> drawRect(MARK_COLOR, Offset(minOf(first.x, last.x), minOf(first.y, last.y)), Size(kotlin.math.abs(last.x - first.x), kotlin.math.abs(last.y - first.y)), style = style)
        WebShape.Type.ELLIPSE -> drawOval(MARK_COLOR, Offset(minOf(first.x, last.x), minOf(first.y, last.y)), Size(kotlin.math.abs(last.x - first.x), kotlin.math.abs(last.y - first.y)), style = style)
        WebShape.Type.ARROW -> drawArrow(first, last, strokePx)
        WebShape.Type.RING -> Unit
    }
}

private fun DrawScope.drawArrow(tail: Offset, head: Offset, strokePx: Float) {
    drawLine(MARK_COLOR, tail, head, strokePx, StrokeCap.Round)
    val angle = atan2(head.y - tail.y, head.x - tail.x)
    val size = strokePx * ARROW_HEAD_STROKES
    for (side in floatArrayOf(ARROW_HEAD_ANGLE, -ARROW_HEAD_ANGLE)) {
        drawLine(MARK_COLOR, head, Offset(head.x + size * cos(angle + side), head.y + size * sin(angle + side)), strokePx, StrokeCap.Round)
    }
}
