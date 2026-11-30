package com.github.krpkbhdn.astrolabe.ui.web

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.ceil
import kotlin.math.floor

/** A whole-pixel rectangle of one viewport shot and the CSS area it covers exactly, which the annotator needs to place marks. */
internal class ShotCrop(val x: Int, val y: Int, val width: Int, val height: Int, val css: CssRect)

/** Cuts the item regions out of ONE viewport capture, so a send hides the overlay and captures once however many items changed. */
internal object ShotCrops {
    /** The crop of every region that lies fully inside the shot's [cssWidth] x [cssHeight] area; the others are left out and need their own capture. */
    fun plan(regions: Map<Long, CssRect>, cssWidth: Double, cssHeight: Double, widthPx: Int, heightPx: Int): Map<Long, ShotCrop> {
        if (cssWidth <= 0.0 || cssHeight <= 0.0 || widthPx <= 0 || heightPx <= 0) return emptyMap()
        val sx = widthPx / cssWidth
        val sy = heightPx / cssHeight
        val out = LinkedHashMap<Long, ShotCrop>()
        regions.forEach { (id, r) ->
            if (r.x < 0.0 || r.y < 0.0 || r.x + r.width > cssWidth || r.y + r.height > cssHeight) return@forEach
            val left = floor(r.x * sx).toInt()
            val top = floor(r.y * sy).toInt()
            val right = minOf(widthPx, ceil((r.x + r.width) * sx).toInt())
            val bottom = minOf(heightPx, ceil((r.y + r.height) * sy).toInt())
            if (right <= left || bottom <= top) return@forEach
            out[id] = ShotCrop(left, top, right - left, bottom - top, CssRect(left / sx, top / sy, (right - left) / sx, (bottom - top) / sy))
        }
        return out
    }

    /** The PNG of [crop] cut from [png]; null when the bytes are not an image or the crop does not fit it. */
    fun cut(png: ByteArray, crop: ShotCrop): ByteArray? {
        val image: BufferedImage = ImageIO.read(ByteArrayInputStream(png)) ?: return null
        if (crop.x + crop.width > image.width || crop.y + crop.height > image.height) return null
        val out = ByteArrayOutputStream()
        ImageIO.write(image.getSubimage(crop.x, crop.y, crop.width, crop.height), "png", out)
        return out.toByteArray()
    }
}
