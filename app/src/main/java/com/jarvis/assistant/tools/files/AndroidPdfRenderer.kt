package com.jarvis.assistant.tools.files

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream

/**
 * Designed PDF drawn with the phone's own fonts, used for text the built-in PDF fonts cannot draw
 * (Bengali, Hindi and other scripts, emoji).
 */
internal object AndroidPdfRenderer {
    val available: Boolean get() = System.getProperty("java.vm.name").orEmpty().contains("Dalvik", true)

    fun render(content: String, images: Map<String, DocImage> = emptyMap()): ByteArray {
        val (theme, body) = DocTheme.of(content)
        val doc = PdfDocument()
        val width = 595
        val height = 842
        val margin = 54f
        val textWidth = (width - 2 * margin).toInt()
        val night = Color.parseColor("#" + theme.night)
        val accent = Color.parseColor("#" + theme.accent)
        val tint = Color.parseColor("#" + theme.tint)
        val ink = Color.rgb(33, 38, 51)
        var number = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, number).create())
        var y = margin
        fun footer() {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 8f; textAlign = Paint.Align.RIGHT }
            page.canvas.drawText("Page $number", width - margin, height - 28f, p)
        }
        fun next() {
            footer(); doc.finishPage(page); number++
            page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, number).create())
            y = margin
        }
        fun write(text: String, size: Float, color: Int, bold: Boolean = false, indent: Float = 0f, after: Float = 8f, bullet: String? = null, shade: Boolean = false) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size; this.color = color
                typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
            }
            val w = (textWidth - indent).toInt()
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1.08f).build()
            for (i in 0 until layout.lineCount) {
                val top = layout.getLineTop(i)
                val h = (layout.getLineBottom(i) - top).toFloat()
                if (y + h > height - 64f) next()
                if (shade) page.canvas.drawRect(margin, y, width - margin, y + h, Paint().apply { this.color = tint })
                if (i == 0 && bullet != null) page.canvas.drawText(bullet, margin + 4f, y + layout.getLineBaseline(0), paint)
                page.canvas.save()
                page.canvas.clipRect(margin, y, width - margin, y + h)
                page.canvas.translate(margin + indent, y - top)
                layout.draw(page.canvas)
                page.canvas.restore()
                y += h
            }
            y += after
        }
        page.canvas.drawRect(0f, 0f, width.toFloat(), 14f, Paint().apply { color = night })
        page.canvas.drawRect(0f, 14f, width.toFloat(), 19f, Paint().apply { color = accent })
        for (block in RichText.parse(body)) {
            when (block) {
                is Block.Heading -> {
                    y += 8f
                    if (y > height - 150f) next()
                    write(block.text, if (block.level == 1) 24f else if (block.level == 2) 16f else 13f, if (block.level <= 2) night else accent, bold = true, after = 4f)
                    if (block.level <= 2) { page.canvas.drawRect(margin, y, margin + 36f, y + 3f, Paint().apply { color = accent }); y += 12f }
                }
                is Block.Paragraph -> write(block.text, 11f, ink)
                is Block.Bullet -> write(block.text, 11f, ink, indent = 22f, after = 4f, bullet = block.marker ?: "•")
                is Block.Quote -> write(block.text, 11.5f, ink, indent = 14f, shade = true)
                is Block.Code -> write(block.lines.joinToString("\n"), 9f, ink, indent = 10f, shade = true)
                is Block.Table -> {
                    block.rows.forEachIndexed { r, row -> write(row.joinToString("   |   "), 10f, if (r == 0) night else ink, bold = r == 0, indent = 8f, after = 2f, shade = r % 2 == 0) }
                    y += 8f
                }
                is Block.Chart -> {
                    write(block.title, 12f, night, bold = true, after = 4f)
                    val maxVal = block.series.maxOfOrNull { kotlin.math.abs(it.second) }?.coerceAtLeast(1.0) ?: 1.0
                    for ((lbl, v) in block.series) {
                        val barW = ((kotlin.math.abs(v) / maxVal) * 240.0).coerceAtLeast(6.0).toFloat()
                        if (y + 20f > height - 64f) next()
                        write("${lbl.take(20)}: $v", 9.5f, ink, indent = 4f, after = 2f)
                        page.canvas.drawRect(margin + 170f, (y - 12f).coerceAtLeast(margin), margin + 170f + barW, (y - 4f).coerceAtLeast(margin + 4f), Paint().apply { color = accent })
                    }
                    y += 8f
                }
                is Block.Image -> images[block.source]?.let { image ->
                    val bitmap = android.graphics.BitmapFactory.decodeByteArray(image.jpeg, 0, image.jpeg.size)
                    if (bitmap != null) {
                        var w = textWidth.toFloat()
                        var h = w * image.height / image.width
                        if (h > 300f) { h = 300f; w = h * image.width / image.height }
                        if (y + h > height - 90f) next()
                        val x = margin + (textWidth - w) / 2
                        page.canvas.drawBitmap(bitmap, null, android.graphics.RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
                        y += h + 6f
                        if (block.caption.isNotBlank()) write(block.caption, 9f, Color.GRAY, after = 10f)
                        bitmap.recycle()
                    }
                }
                Block.Rule -> { y += 8f; page.canvas.drawRect(margin, y, width - margin, y + 1f, Paint().apply { color = Color.LTGRAY }); y += 10f }
            }
        }
        footer(); doc.finishPage(page)
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }
}
