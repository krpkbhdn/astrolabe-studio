package com.github.krpkbhdn.astrolabe.ui.web.browser

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt

/** Size limits for a shot: the short side up to [shortSide] and the long side up to [longSide]. */
data class ShotFit(val shortSide: Int, val longSide: Int) {
    companion object {
        /** Scales down only, keeping the aspect ratio; a size that already fits is returned unchanged. */
        fun size(width: Int, height: Int, shortSide: Int, longSide: Int): Pair<Int, Int> {
            val short = minOf(width, height)
            val long = maxOf(width, height)
            val scale = minOf(1.0, shortSide.toDouble() / short, longSide.toDouble() / long)
            if (scale >= 1.0) return width to height
            return width.scaleTo(scale) to height.scaleTo(scale)
        }

        private fun Int.scaleTo(scale: Double) = (this * scale).roundToInt().coerceAtLeast(1)
    }
}

/** Crops a DIP rectangle out of a frame painted at [scale] physical pixels per DIP. */
object FrameCrop {
    /** Draws the region (optionally fitted down) into a new image under the caller's frame lease; the caller closes it and encodes it outside the lease. */
    fun image(image: Image?, scale: Double, xDip: Int, yDip: Int, widthDip: Int, heightDip: Int, fit: ShotFit? = null): Image? {
        if (image == null || widthDip <= 0 || heightDip <= 0) return null
        val left = (xDip * scale).roundToInt().coerceAtLeast(0)
        val top = (yDip * scale).roundToInt().coerceAtLeast(0)
        val right = ((xDip + widthDip) * scale).roundToInt().coerceAtMost(image.width)
        val bottom = ((yDip + heightDip) * scale).roundToInt().coerceAtMost(image.height)
        if (right <= left || bottom <= top) return null
        val (outW, outH) = fit?.let { ShotFit.size(right - left, bottom - top, it.shortSide, it.longSide) } ?: ((right - left) to (bottom - top))
        val sampling = if (outW < right - left || outH < bottom - top) FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR) else SamplingMode.DEFAULT
        Surface.makeRasterN32Premul(outW, outH).use { surface ->
            surface.canvas.drawImageRect(
                image,
                Rect.makeLTRB(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()),
                Rect.makeWH(outW.toFloat(), outH.toFloat()),
                sampling, null, true,
            )
            return surface.makeImageSnapshot()
        }
    }

    fun encode(image: Image): ByteArray? = image.encodeToData(EncodedImageFormat.PNG)?.bytes

    fun png(image: Image?, scale: Double, xDip: Int, yDip: Int, widthDip: Int, heightDip: Int, fit: ShotFit? = null): ByteArray? =
        image(image, scale, xDip, yDip, widthDip, heightDip, fit)?.use { encode(it) }
}

/** Whether a frame of [frameWidthPx] x [frameHeightPx] belongs to a view of the given DIP size; fractional densities round, so a couple of pixels are allowed. */
internal fun frameFits(frameWidthPx: Int, frameHeightPx: Int, viewWidthDip: Int, viewHeightDip: Int, density: Double): Boolean =
    kotlin.math.abs(frameWidthPx - viewWidthDip * density) <= FRAME_SIZE_TOLERANCE_PX &&
        kotlin.math.abs(frameHeightPx - viewHeightDip * density) <= FRAME_SIZE_TOLERANCE_PX

private const val FRAME_SIZE_TOLERANCE_PX = 2.0
