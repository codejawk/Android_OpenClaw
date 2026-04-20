package com.example.aiagent.widget

import android.graphics.*

/**
 * CollageEngine — builds a single Bitmap collage from a list of photo Bitmaps.
 *
 * Supported layouts (chosen automatically by photo count):
 *   1 photo  → full frame
 *   2 photos → side by side
 *   3 photos → one large top + two small bottom
 *   4 photos → 2×2 grid
 *   5 photos → one large left + 2×2 right
 *   6 photos → 2×3 grid
 *   7–9 photos → 3×3 grid (fewer photos leave last cell blank/dark)
 *
 * All photos are center-cropped into their cell — no black bars, no distortion.
 * A small rounded corner and thin gap between cells gives a polished look.
 */
object CollageEngine {

    private const val GAP = 6       // px gap between cells
    private const val CORNER = 12f  // rounded corner radius on final output

    /**
     * Build a square collage bitmap of [outputSize]×[outputSize] pixels.
     * Bitmaps are scaled and center-cropped to fill each cell.
     */
    fun build(bitmaps: List<Bitmap>, outputSize: Int = 720): Bitmap {
        if (bitmaps.isEmpty()) return makePlaceholder(outputSize)

        val output = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.parseColor("#1A1A1A"))  // dark background for gaps

        val cells = layoutCells(bitmaps.size, outputSize)
        bitmaps.take(cells.size).forEachIndexed { i, bmp ->
            drawCroppedBitmap(canvas, bmp, cells[i])
        }

        // Round the corners of the final output
        val rounded = roundCorners(output, CORNER)
        output.recycle()
        return rounded
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Layout definitions — each cell is a RectF(left, top, right, bottom)
    // ─────────────────────────────────────────────────────────────────────────

    private fun layoutCells(count: Int, s: Int): List<RectF> {
        val g = GAP.toFloat()
        val h = s.toFloat()
        return when {
            count == 1 -> listOf(
                RectF(0f, 0f, h, h)
            )
            count == 2 -> listOf(
                RectF(0f,         0f, h/2 - g/2, h),
                RectF(h/2 + g/2, 0f, h,          h)
            )
            count == 3 -> listOf(
                // Big photo on top, two smaller on bottom
                RectF(0f,         0f,       h,          h*0.60f - g/2),
                RectF(0f,         h*0.60f + g/2, h/2 - g/2, h),
                RectF(h/2 + g/2, h*0.60f + g/2, h,          h)
            )
            count == 4 -> grid(2, 2, s)
            count == 5 -> listOf(
                // Large photo on left half, 2×2 grid on right half
                RectF(0f,         0f,       h/2 - g/2, h),
                RectF(h/2 + g/2, 0f,       h,          h/2 - g/2),
                RectF(h/2 + g/2, h/2+g/2, h,          h),
                // fill remaining with 3rd and 4th as a vertical pair in right column
                RectF(h/2 + g/2, h/4 - g/4, h, h/2 - g/2),
                RectF(h/2 + g/2, h/2 + g/2, h, h*3/4 - g/4)
            ).take(count)
            count == 6 -> grid(2, 3, s)
            else        -> grid(3, 3, s)  // 7, 8, 9 all use 3×3
        }
    }

    /** Generates a uniform rows×cols grid of cells. */
    private fun grid(rows: Int, cols: Int, s: Int): List<RectF> {
        val g = GAP.toFloat()
        val cellW = (s - g * (cols - 1)) / cols
        val cellH = (s - g * (rows - 1)) / rows
        val cells = mutableListOf<RectF>()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val left  = c * (cellW + g)
                val top   = r * (cellH + g)
                cells.add(RectF(left, top, left + cellW, top + cellH))
            }
        }
        return cells
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Drawing helpers
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Center-crops [src] bitmap into [dst] rect on [canvas].
     * This fills the cell completely with no black bars — same as CSS object-fit:cover.
     */
    private fun drawCroppedBitmap(canvas: Canvas, src: Bitmap, dst: RectF) {
        val dstW = dst.width()
        val dstH = dst.height()
        val srcW = src.width.toFloat()
        val srcH = src.height.toFloat()

        // Scale so the smaller dimension fills the cell
        val scale = maxOf(dstW / srcW, dstH / srcH)

        val scaledW = srcW * scale
        val scaledH = srcH * scale

        // Center-crop: offset so we draw from the middle
        val offsetX = (scaledW - dstW) / 2f
        val offsetY = (scaledH - dstH) / 2f

        canvas.save()
        canvas.clipRect(dst)
        canvas.translate(dst.left - offsetX, dst.top - offsetY)
        canvas.scale(scale, scale)
        canvas.drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
    }

    /** Applies rounded corners to a bitmap. */
    private fun roundCorners(src: Bitmap, radius: Float): Bitmap {
        val output = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint  = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect   = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return output
    }

    /** Returns a dark placeholder bitmap when no photos are available. */
    private fun makePlaceholder(size: Int): Bitmap {
        val bmp    = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.parseColor("#2D2D2D"))
        val paint  = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color     = Color.parseColor("#666666")
            textSize  = size * 0.08f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("No photos found", size / 2f, size / 2f, paint)
        return bmp
    }
}
