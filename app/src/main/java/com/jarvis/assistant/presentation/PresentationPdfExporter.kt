package com.jarvis.assistant.presentation

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.jarvis.assistant.gmail.PdfLinkAnnotator
import java.io.File
import java.io.FileOutputStream

/**
 * Multi-page vector 16:9 PDF exporter for [PresentationDeck] using Android's [PdfDocument],
 * with a pure-Kotlin ISO-32000 PDF 1.4 fallback when native PDF rendering is unavailable.
 */
object PresentationPdfExporter {

    private const val PAGE_W = 1280
    private const val PAGE_H = 720

    fun exportToFile(deck: PresentationDeck, outputFile: File): File {
        outputFile.parentFile?.mkdirs()
        val renderedOk = runCatching {
            renderWithAndroidPdfDocument(deck, outputFile)
            outputFile.isFile && outputFile.length() >= 100L
        }.getOrDefault(false)

        if (!renderedOk) {
            val pagesLines = buildFallbackPages(deck)
            PdfLinkAnnotator.writePureKotlinPdf(
                outputFile = outputFile,
                pagesLines = pagesLines,
                links = emptyList(),
                pageWidthPt = PAGE_W,
                pageHeightPt = PAGE_H
            )
        }
        return outputFile
    }

    private fun buildFallbackPages(deck: PresentationDeck): List<List<String>> =
        deck.slides.mapIndexed { idx, slide ->
            buildList {
                add("${deck.title}  |  Slide ${idx + 1} / ${deck.slides.size}")
                add("Theme: ${deck.preset.displayName}  |  Transition: ${slide.transition.label}")
                add(slide.title)
                slide.elements.forEach { el ->
                    when (el.kind) {
                        SlideElementKind.HEADING, SlideElementKind.SUBTITLE, SlideElementKind.BODY ->
                            if (el.text.isNotBlank()) add(el.text)
                        SlideElementKind.BULLETS ->
                            el.bullets.forEach { b -> add("• $b") }
                        SlideElementKind.METRIC_CARD ->
                            add("${el.metricValue} — ${el.title}")
                        SlideElementKind.CHART ->
                            el.chart?.let { c ->
                                val summary = c.series.firstOrNull()?.let { s ->
                                    c.categories.zip(s.values).joinToString(", ") { (k, v) -> "$k: $v" }
                                }.orEmpty()
                                add("[Chart: ${c.title}] $summary")
                            }
                        SlideElementKind.TABLE ->
                            el.table?.let { t ->
                                add("[Table] ${t.headers.joinToString(" | ")}")
                                t.rows.take(8).forEach { r -> add("  ${r.joinToString(" | ")}") }
                            }
                        SlideElementKind.THREE_D_SCENE ->
                            add("[3D Visual: ${el.threeDType.label}]")
                        SlideElementKind.IMAGE ->
                            if (!el.imagePath.isNullOrBlank()) add("[Image: ${File(el.imagePath).name}]")
                    }
                }
                if (slide.speakerNotes.isNotBlank()) {
                    add("Speaker Notes: ${slide.speakerNotes}")
                }
            }
        }.ifEmpty { listOf(listOf(deck.title.ifBlank { "JARVIS Presentation" })) }

    private fun renderWithAndroidPdfDocument(deck: PresentationDeck, outputFile: File) {
        val doc = PdfDocument()
        val p = deck.preset
        val bgCol = parseHex(p.bgHex)
        val surfCol = parseHex(p.surfaceHex)
        val accCol = parseHex(p.accentHex)
        val secCol = parseHex(p.secondaryHex)
        val txtCol = parseHex(p.textPrimaryHex)
        val mutCol = parseHex(p.textMutedHex)

        val bgPaint = Paint().apply { color = bgCol; style = Paint.Style.FILL }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfCol; style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accCol; style = Paint.Style.STROKE; strokeWidth = 2f }
        val accPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accCol; style = Paint.Style.FILL }
        val secPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secCol; style = Paint.Style.FILL }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = txtCol; textSize = 36f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mutCol; textSize = 18f }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = txtCol; textSize = 16f }
        val metricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accCol; textSize = 38f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }

        try {
            deck.slides.forEachIndexed { idx, slide ->
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, idx + 1).create()
                val page = doc.startPage(pageInfo)
                val canvas = page.canvas

                canvas.drawRect(0f, 0f, PAGE_W.toFloat(), PAGE_H.toFloat(), bgPaint)
                canvas.drawRect(0f, 0f, PAGE_W.toFloat(), 8f, accPaint)

                // Draw optional 3D snapshot first
                slide.captured3dSnapshotPath?.let(::File)?.takeIf { it.isFile && it.length() > 0 }?.let { snap ->
                    runCatching {
                        BitmapFactory.decodeFile(snap.absolutePath)?.let { bmp ->
                            val dst = Rect((PAGE_W * 0.58f).toInt(), (PAGE_H * 0.16f).toInt(), (PAGE_W * 0.95f).toInt(), (PAGE_H * 0.85f).toInt())
                            canvas.drawBitmap(bmp, null, dst, null)
                            bmp.recycle()
                        }
                    }
                }

                slide.elements.forEach { el ->
                    val x = el.xPct / 100f * PAGE_W
                    val y = el.yPct / 100f * PAGE_H
                    val w = el.wPct / 100f * PAGE_W
                    val h = el.hPct / 100f * PAGE_H
                    val box = RectF(x, y, x + w, y + h)

                    when (el.kind) {
                        SlideElementKind.HEADING -> drawWrappedText(canvas, el.text.ifBlank { slide.title }, x, y + 36f, w, titlePaint, 42f)
                        SlideElementKind.SUBTITLE, SlideElementKind.BODY -> drawWrappedText(canvas, el.text, x, y + 20f, w, subPaint, 24f)
                        SlideElementKind.BULLETS -> {
                            canvas.drawRoundRect(box, 14f, 14f, cardPaint)
                            var cy = y + 34f
                            el.bullets.forEach { b ->
                                canvas.drawCircle(x + 22f, cy - 6f, 4f, accPaint)
                                cy = drawWrappedText(canvas, b, x + 36f, cy, w - 50f, bodyPaint, 24f) + 12f
                            }
                        }
                        SlideElementKind.METRIC_CARD -> {
                            canvas.drawRoundRect(box, 16f, 16f, cardPaint)
                            canvas.drawRoundRect(box, 16f, 16f, strokePaint)
                            canvas.drawText(el.metricValue, x + 22f, y + h * 0.45f, metricPaint)
                            drawWrappedText(canvas, el.title, x + 22f, y + h * 0.72f, w - 36f, subPaint, 22f)
                        }
                        SlideElementKind.CHART -> {
                            canvas.drawRoundRect(box, 16f, 16f, cardPaint)
                            el.chart?.let { drawChart(canvas, it, box, bodyPaint, accPaint, secPaint) }
                        }
                        SlideElementKind.TABLE -> {
                            canvas.drawRoundRect(box, 14f, 14f, cardPaint)
                            el.table?.let { drawTable(canvas, it, box, bodyPaint, strokePaint) }
                        }
                        SlideElementKind.THREE_D_SCENE -> {
                            if (slide.captured3dSnapshotPath == null) {
                                canvas.drawRoundRect(box, 18f, 18f, cardPaint)
                                canvas.drawRoundRect(box, 18f, 18f, strokePaint)
                                drawWrappedText(canvas, "3D: ${el.threeDType.label}", x + 20f, y + h * 0.5f, w - 36f, subPaint, 24f)
                            }
                        }
                        SlideElementKind.IMAGE -> {
                            el.imagePath?.let(::File)?.takeIf { it.isFile }?.let { img ->
                                runCatching {
                                    BitmapFactory.decodeFile(img.absolutePath)?.let { bmp ->
                                        canvas.drawBitmap(bmp, null, box, null)
                                        bmp.recycle()
                                    }
                                }
                            }
                        }
                    }
                }

                // Footer slide number
                canvas.drawText("${deck.title.take(40)} · ${idx + 1} / ${deck.slides.size}", 40f, PAGE_H - 22f, subPaint)
                doc.finishPage(page)
            }

            FileOutputStream(outputFile).use { fos -> doc.writeTo(fos) }
        } finally {
            runCatching { doc.close() }
        }
    }

    private fun drawChart(canvas: Canvas, chart: SlideChartSpec, box: RectF, textPaint: Paint, accPaint: Paint, secPaint: Paint) {
        canvas.drawText(chart.title, box.left + 20f, box.top + 30f, textPaint)
        val vals = chart.series.firstOrNull()?.values.orEmpty()
        if (vals.isEmpty()) return
        val maxVal = vals.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val chartLeft = box.left + 32f
        val chartRight = box.right - 32f
        val chartTop = box.top + 56f
        val chartBottom = box.bottom - 44f
        val slotW = (chartRight - chartLeft) / vals.size.coerceAtLeast(1)

        vals.forEachIndexed { idx, v ->
            val ratio = (v / maxVal).toFloat().coerceIn(0.05f, 1f)
            val barH = (chartBottom - chartTop) * ratio
            val barLeft = chartLeft + idx * slotW + slotW * 0.2f
            val barRight = chartLeft + (idx + 1) * slotW - slotW * 0.2f
            canvas.drawRoundRect(RectF(barLeft, chartBottom - barH, barRight, chartBottom), 6f, 6f, if (idx % 2 == 0) accPaint else secPaint)
            val cat = chart.categories.getOrNull(idx).orEmpty()
            canvas.drawText(cat, barLeft, chartBottom + 22f, textPaint)
        }
    }

    private fun drawTable(canvas: Canvas, table: SlideTableSpec, box: RectF, textPaint: Paint, borderPaint: Paint) {
        val cols = table.headers.size.coerceAtLeast(1)
        val totalRows = table.rows.size + 1
        val colW = box.width() / cols
        val rowH = box.height() / totalRows.coerceAtLeast(1)
        table.headers.forEachIndexed { c, h ->
            canvas.drawText(h.take(24), box.left + c * colW + 14f, box.top + rowH * 0.6f, textPaint)
        }
        table.rows.forEachIndexed { r, row ->
            val y = box.top + (r + 1) * rowH
            canvas.drawLine(box.left + 8f, y, box.right - 8f, y, borderPaint)
            row.forEachIndexed { c, cell ->
                canvas.drawText(cell.take(24), box.left + c * colW + 14f, y + rowH * 0.6f, textPaint)
            }
        }
    }

    private fun drawWrappedText(canvas: Canvas, text: String, x: Float, startY: Float, maxW: Float, paint: Paint, lineH: Float): Float {
        var y = startY
        val words = text.split(Regex("\\s+"))
        var line = ""
        for (w in words) {
            val cand = if (line.isEmpty()) w else "$line $w"
            if (paint.measureText(cand) <= maxW) {
                line = cand
            } else {
                if (line.isNotEmpty()) { canvas.drawText(line, x, y, paint); y += lineH }
                line = w
            }
        }
        if (line.isNotEmpty()) { canvas.drawText(line, x, y, paint); y += lineH }
        return y
    }

    private fun parseHex(hex: String): Int =
        runCatching { Color.parseColor("#${hex.trimStart('#')}") }.getOrDefault(Color.DKGRAY)
}
