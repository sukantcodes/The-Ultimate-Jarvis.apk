package com.jarvis.assistant.tools.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream

/**
 * Draws the [PdfLayout] pages with the phone's own fonts, used for text the built-in PDF fonts cannot draw
 * (Bengali, Hindi and other scripts, emoji). The design is the same; links are not clickable here.
 */
internal object AndroidPdfRenderer {
    val available: Boolean get() = System.getProperty("java.vm.name").orEmpty().contains("Dalvik", true)

    private fun paint(face: Face, size: Double, color: String = "000000") = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = size.toFloat()
        this.color = Color.parseColor("#$color")
        val family = if (face.mono) Typeface.MONOSPACE else if (face.serif) Typeface.SERIF else Typeface.SANS_SERIF
        val style = if (face.bold && face.italic) Typeface.BOLD_ITALIC else if (face.bold) Typeface.BOLD else if (face.italic) Typeface.ITALIC else Typeface.NORMAL
        typeface = Typeface.create(family, style)
    }

    private fun fill(color: String) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.parseColor("#$color") }

    fun render(content: String, images: Map<String, DocImage> = emptyMap()): ByteArray {
        val pages = PdfLayout(PdfSpec.parse(content), images, Measure { text, face, size -> paint(face, size).measureText(text).toDouble() }).pages()
        val bitmaps = HashMap<String, Bitmap?>()
        val doc = PdfDocument()
        pages.forEachIndexed { i, ops ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PdfLayout.W.toInt(), PdfLayout.H.toInt(), i + 1).create())
            val canvas = page.canvas
            for (op in ops) when (op) {
                is Op.Rect -> canvas.drawRect(op.x.toFloat(), op.y.toFloat(), (op.x + op.w).toFloat(), (op.y + op.h).toFloat(), fill(op.color))
                is Op.Stroke -> canvas.drawRect(op.x.toFloat(), op.y.toFloat(), (op.x + op.w).toFloat(), (op.y + op.h).toFloat(), fill(op.color).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = op.width.toFloat()
                    if (op.dashed) pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
                })
                is Op.Shape -> {
                    val path = Path()
                    op.points.forEachIndexed { k, (x, y) -> if (k == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat()) }
                    path.close()
                    canvas.drawPath(path, fill(op.color))
                }
                is Op.Text -> {
                    var x = op.x.toFloat()
                    for (run in op.runs) {
                        val p = paint(run.face, op.size, run.color)
                        canvas.drawText(run.text, x, op.y.toFloat(), p)
                        x += p.measureText(run.text)
                    }
                }
                is Op.Picture -> {
                    val bitmap = bitmaps.getOrPut(op.source) { images[op.source]?.let { BitmapFactory.decodeByteArray(it.jpeg, 0, it.jpeg.size) } } ?: continue
                    val scale = maxOf(op.w / bitmap.width, op.h / bitmap.height)
                    val w = (op.w / scale).toInt().coerceIn(1, bitmap.width)
                    val h = (op.h / scale).toInt().coerceIn(1, bitmap.height)
                    val left = (bitmap.width - w) / 2
                    val top = (bitmap.height - h) / 2
                    canvas.drawBitmap(bitmap, Rect(left, top, left + w, top + h),
                        RectF(op.x.toFloat(), op.y.toFloat(), (op.x + op.w).toFloat(), (op.y + op.h).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                is Op.Watermark -> {
                    val p = paint(Face.SANS_B, 46.0, op.color).apply { alpha = 33; textAlign = Paint.Align.CENTER }
                    canvas.save()
                    canvas.rotate(-45f, (PdfLayout.W / 2).toFloat(), (PdfLayout.H / 2).toFloat())
                    canvas.drawText(op.text, (PdfLayout.W / 2).toFloat(), (PdfLayout.H / 2).toFloat(), p)
                    canvas.restore()
                }
                is Op.Link -> Unit
            }
            doc.finishPage(page)
        }
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        bitmaps.values.forEach { it?.recycle() }
        return out.toByteArray()
    }
}
