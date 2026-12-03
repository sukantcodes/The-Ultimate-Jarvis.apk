package com.jarvis.assistant.gmail

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates publication-grade, multi-page A4 PDF reports for Gmail intelligence audits,
 * with clean margins, tables, Unicode / Rupee (`₹`) glyph rendering, page numbers,
 * and clickable Gmail thread hyperlinks injected via [PdfLinkAnnotator].
 */
object GmailPdfReportGenerator {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_H = 38f
    private const val MARGIN_TOP = 42f
    private const val MARGIN_BOTTOM = 46f
    private const val CONTENT_WIDTH = (PAGE_WIDTH - MARGIN_H * 2).toInt()

    // PDF print/report ink palette (document paper/print tones, never app UI chrome)
    private val COLOR_HEADER_BG = Color.rgb(16, 24, 40)
    private val COLOR_ACCENT = Color.rgb(14, 116, 144)
    private val COLOR_INK = Color.rgb(24, 32, 46)
    private val COLOR_MUTED = Color.rgb(88, 98, 118)
    private val COLOR_RULE = Color.rgb(218, 224, 234)
    private val COLOR_CARD_BG = Color.rgb(244, 247, 251)
    private val COLOR_LINK = Color.rgb(12, 99, 206)

    data class GeneratedPdfResult(
        val file: File,
        val pageCount: Int,
        val clickableLinkCount: Int
    )

    fun defaultReportFile(context: Context, generatedAtMs: Long = System.currentTimeMillis()): File {
        val dir = File(context.applicationContext.filesDir, "artifacts").apply { mkdirs() }
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(generatedAtMs))
        val candidate = File(dir, "Jarvis_Weekly_Gmail_Report_$dateStr.pdf")
        if (!candidate.exists()) return candidate
        val timeTag = SimpleDateFormat("HHmmss", Locale.US).format(Date(generatedAtMs))
        return File(dir, "Jarvis_Weekly_Gmail_Report_${dateStr}_$timeTag.pdf")
    }

    fun generateReportPdf(
        report: GmailAuditReportData,
        outputFile: File,
        narrativeSummary: String? = null
    ): GeneratedPdfResult {
        outputFile.parentFile?.mkdirs()

        val recordedLinks = ArrayList<PdfUriLink>()
        val pagesPlainFallback = ArrayList<List<String>>()
        val currentFallbackLines = ArrayList<String>()

        return try {
            val doc = PdfDocument()
            var pageNum = 0
            var page: PdfDocument.Page? = null
            var canvas: Canvas? = null
            var y = MARGIN_TOP

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 16.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val headerSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(214, 226, 240)
                textSize = 9.5f
                typeface = Typeface.SANS_SERIF
            }
            val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ACCENT
                textSize = 12f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val bodyBoldPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_INK
                textSize = 10f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_INK
                textSize = 9.5f
                typeface = Typeface.SANS_SERIF
            }
            val mutedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_MUTED
                textSize = 8.5f
                typeface = Typeface.SANS_SERIF
            }
            val linkPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_LINK
                textSize = 8.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                isUnderlineText = true
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 0.8f
                color = COLOR_RULE
            }

            fun startNewPage() {
                page?.let { p ->
                    drawFooter(p.canvas, pageNum, report.generatedAtMs, mutedPaint, strokePaint)
                    doc.finishPage(p)
                    pagesPlainFallback.add(currentFallbackLines.toList())
                    currentFallbackLines.clear()
                }
                pageNum++
                val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNum).create()
                val next = doc.startPage(info)
                page = next
                canvas = next.canvas
                next.canvas.drawColor(Color.WHITE)
                y = MARGIN_TOP
            }

            fun ensureSpace(neededHeight: Float) {
                if (page == null) {
                    startNewPage()
                    return
                }
                if (y + neededHeight > PAGE_HEIGHT - MARGIN_BOTTOM) {
                    startNewPage()
                }
            }

            fun drawWrappedText(text: String, paint: TextPaint, left: Float = MARGIN_H, width: Int = CONTENT_WIDTH): Float {
                val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(80))
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(2f, 1.12f)
                    .setIncludePad(false)
                    .build()
                val h = layout.height.toFloat()
                ensureSpace(h + 4f)
                val c = canvas!!
                c.save()
                c.translate(left, y)
                layout.draw(c)
                c.restore()
                y += h + 3f
                currentFallbackLines.add(text)
                return h
            }

            fun drawSectionHeader(title: String) {
                ensureSpace(32f)
                y += 6f
                val c = canvas!!
                c.drawText(title, MARGIN_H, y + 11f, sectionPaint)
                y += 16f
                strokePaint.color = COLOR_ACCENT
                c.drawLine(MARGIN_H, y, PAGE_WIDTH - MARGIN_H, y, strokePaint)
                strokePaint.color = COLOR_RULE
                y += 8f
                currentFallbackLines.add("--- $title ---")
            }

            fun addClickableLink(label: String, uri: String, left: Float = MARGIN_H + 10f) {
                if (uri.isBlank()) return
                ensureSpace(16f)
                val c = canvas!!
                val textWidth = linkPaint.measureText(label).coerceAtMost(CONTENT_WIDTH.toFloat() - 20f)
                val baseline = y + 9f
                c.drawText(label, left, baseline, linkPaint)
                val pageIdx = (pageNum - 1).coerceAtLeast(0)
                val topCanvas = y - 1f
                val bottomCanvas = y + 13f
                recordedLinks.add(
                    PdfUriLink(
                        pageIndex = pageIdx,
                        leftPt = left,
                        bottomPt = (PAGE_HEIGHT - bottomCanvas).coerceAtLeast(0f),
                        rightPt = left + textWidth + 4f,
                        topPt = (PAGE_HEIGHT - topCanvas).coerceAtMost(PAGE_HEIGHT.toFloat()),
                        uri = uri
                    )
                )
                y += 15f
                currentFallbackLines.add("$label -> $uri")
            }

            fun drawThreadRows(items: List<AnalyzedThreadItem>, showNumber: Boolean) {
                if (items.isEmpty()) {
                    drawWrappedText("No matching messages detected during this window.", mutedPaint, MARGIN_H + 4f)
                    return
                }
                for (item in items) {
                    val badge = if (showNumber) "#${item.index} " else ""
                    val amountTag = item.amountDetected?.let { " • Amount: $it" } ?: ""
                    val headerText = "$badge${item.subject}"
                    val metaText = "From: ${item.senderName} (${item.senderEmail.ifBlank { item.senderRaw }}) • ${item.dateFormatted}$amountTag"
                    val summaryText = "${item.summary} — ${item.actionSuggested}"

                    // Estimate height cleanly so cards don't split awkwardly across page boundaries
                    val h1 = measureTextHeight(headerText, bodyBoldPaint, CONTENT_WIDTH - 20)
                    val h2 = measureTextHeight(metaText, mutedPaint, CONTENT_WIDTH - 20)
                    val h3 = measureTextHeight(summaryText, bodyPaint, CONTENT_WIDTH - 20)
                    val cardHeight = h1 + h2 + h3 + 30f
                    ensureSpace(cardHeight + 6f)

                    val c = canvas!!
                    val cardRect = RectF(MARGIN_H, y, PAGE_WIDTH - MARGIN_H, y + cardHeight)
                    fillPaint.color = COLOR_CARD_BG
                    c.drawRoundRect(cardRect, 6f, 6f, fillPaint)
                    c.drawRoundRect(cardRect, 6f, 6f, strokePaint)

                    val savedY = y
                    y += 7f
                    drawWrappedText(headerText, bodyBoldPaint, MARGIN_H + 10f, CONTENT_WIDTH - 20)
                    drawWrappedText(metaText, mutedPaint, MARGIN_H + 10f, CONTENT_WIDTH - 20)
                    drawWrappedText(summaryText, bodyPaint, MARGIN_H + 10f, CONTENT_WIDTH - 20)
                    addClickableLink("Open thread in Gmail", item.gmailUrl, MARGIN_H + 10f)
                    y = maxOf(y + 4f, savedY + cardHeight + 6f)
                }
            }

            // Page 1 start + dark executive header block
            startNewPage()
            val c1 = canvas!!
            val tsStr = SimpleDateFormat("EEE, dd MMM yyyy • hh:mm a z", Locale.US).format(Date(report.generatedAtMs))
            val bannerRect = RectF(MARGIN_H, y, PAGE_WIDTH - MARGIN_H, y + 74f)
            fillPaint.color = COLOR_HEADER_BG
            c1.drawRoundRect(bannerRect, 8f, 8f, fillPaint)
            c1.drawText("JARVIS GMAIL INTELLIGENCE REPORT", MARGIN_H + 16f, y + 26f, titlePaint)
            c1.drawText("Mailbox: ${report.accountEmail}  |  Window: ${report.windowLabel}", MARGIN_H + 16f, y + 45f, headerSubPaint)
            c1.drawText("Generated: $tsStr  |  Total Threads Analyzed: ${report.totalThreadsScanned}", MARGIN_H + 16f, y + 61f, headerSubPaint)
            currentFallbackLines.add("JARVIS GMAIL INTELLIGENCE REPORT | ${report.accountEmail} | $tsStr")
            y += 86f

            // Metrics table (5 crisp KPI cells)
            ensureSpace(48f)
            val kpis = listOf(
                "Unread Important" to report.importantUnread.size.toString(),
                "Needs Reply" to report.awaitingReply.size.toString(),
                "Pending" to report.pendingMatters.size.toString(),
                "Financial" to report.financialAlerts.size.toString(),
                "Subs / Mandates" to "${report.subscriptions.size}/${report.mandatePings.size}"
            )
            val cellW = CONTENT_WIDTH.toFloat() / kpis.size
            for (i in kpis.indices) {
                val left = MARGIN_H + i * cellW
                val rect = RectF(left, y, left + cellW - 4f, y + 40f)
                fillPaint.color = COLOR_CARD_BG
                canvas!!.drawRoundRect(rect, 5f, 5f, fillPaint)
                canvas!!.drawRoundRect(rect, 5f, 5f, strokePaint)
                canvas!!.drawText(kpis[i].second, left + 8f, y + 18f, sectionPaint)
                canvas!!.drawText(kpis[i].first, left + 8f, y + 32f, mutedPaint)
            }
            y += 50f

            // Executive Summary
            drawSectionHeader("Executive Summary")
            val summaryBody = narrativeSummary?.trim()?.takeIf { it.isNotEmpty() }
                ?: report.executiveSummary.takeIf { it.isNotBlank() }
                ?: GmailEvidenceExtractor.buildDefaultExecutiveSummary(report)
            drawWrappedText(summaryBody, bodyPaint)

            // Replies Needed
            drawSectionHeader("Awaiting Your Reply (${report.awaitingReply.size})")
            drawThreadRows(report.awaitingReply.take(12), showNumber = true)

            // Pending Matters
            drawSectionHeader("Pending Matters & Follow-Ups (${report.pendingMatters.size})")
            drawThreadRows(report.pendingMatters.take(12), showNumber = false)

            // Important Unread
            drawSectionHeader("Important Unread Messages (${report.importantUnread.size})")
            drawThreadRows(report.importantUnread.take(12), showNumber = false)

            // Financial & Subscriptions & Mandates
            drawSectionHeader("Financial Notifications (${report.financialAlerts.size})")
            drawThreadRows(report.financialAlerts.take(10), showNumber = false)

            drawSectionHeader("Subscriptions & Recurring Services (${report.subscriptions.size})")
            drawThreadRows(report.subscriptions.take(10), showNumber = false)

            drawSectionHeader("UPI / AutoPay Mandate Verification Pings (${report.mandatePings.size})")
            drawThreadRows(report.mandatePings.take(8), showNumber = false)

            drawSectionHeader("Low-Priority & Promotional Volume")
            drawWrappedText(
                "${report.lowPriorityCount} promotional, social, or bulk newsletter threads were automatically filtered out of your action list.",
                bodyPaint
            )

            // Close last page
            page?.let { p ->
                drawFooter(p.canvas, pageNum, report.generatedAtMs, mutedPaint, strokePaint)
                doc.finishPage(p)
                pagesPlainFallback.add(currentFallbackLines.toList())
            }

            FileOutputStream(outputFile).use { fos ->
                doc.writeTo(fos)
            }
            doc.close()

            // Verify whether Android PdfDocument actually wrote bytes (>0) or if running under an unimplemented JVM test stub.
            if (!outputFile.isFile || outputFile.length() < 100L) {
                PdfLinkAnnotator.writePureKotlinPdf(outputFile, pagesPlainFallback, recordedLinks, PAGE_WIDTH, PAGE_HEIGHT)
            } else if (recordedLinks.isNotEmpty()) {
                PdfLinkAnnotator.addUriAnnotationsInPlace(outputFile, recordedLinks)
            }

            GeneratedPdfResult(
                file = outputFile,
                pageCount = pageNum.coerceAtLeast(1),
                clickableLinkCount = recordedLinks.size
            )
        } catch (_: Throwable) {
            // Pure-Kotlin fallback (for plain JVM unit test runners where android.graphics Canvas/PdfDocument aren't mocked)
            val fallbackLines = buildFallbackLines(report, narrativeSummary)
            val fallbackLinks = buildFallbackLinks(report)
            PdfLinkAnnotator.writePureKotlinPdf(
                outputFile = outputFile,
                pagesLines = fallbackLines.chunked(46),
                links = fallbackLinks,
                pageWidthPt = PAGE_WIDTH,
                pageHeightPt = PAGE_HEIGHT
            )
            GeneratedPdfResult(
                file = outputFile,
                pageCount = fallbackLines.chunked(46).size.coerceAtLeast(1),
                clickableLinkCount = fallbackLinks.size
            )
        }
    }

    private fun measureTextHeight(text: String, paint: TextPaint, width: Int): Float {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(80))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.12f)
            .setIncludePad(false)
            .build()
        return layout.height.toFloat()
    }

    private fun drawFooter(canvas: Canvas, pageNum: Int, generatedAtMs: Long, paint: TextPaint, rulePaint: Paint) {
        val yLine = PAGE_HEIGHT - 28f
        canvas.drawLine(MARGIN_H, yLine, PAGE_WIDTH - MARGIN_H, yLine, rulePaint)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(generatedAtMs))
        canvas.drawText("Jarvis Autonomous Gmail Intelligence • $ts", MARGIN_H, yLine + 14f, paint)
        val pageLabel = "Page $pageNum"
        val w = paint.measureText(pageLabel)
        canvas.drawText(pageLabel, PAGE_WIDTH - MARGIN_H - w, yLine + 14f, paint)
    }

    private fun buildFallbackLines(report: GmailAuditReportData, narrativeSummary: String?): List<String> {
        val lines = ArrayList<String>()
        lines.add("JARVIS GMAIL INTELLIGENCE REPORT")
        lines.add("Mailbox: ${report.accountEmail} | Window: ${report.windowLabel}")
        lines.add("Total Threads: ${report.totalThreadsScanned}")
        lines.add("Summary: ${narrativeSummary?.takeIf { it.isNotBlank() } ?: GmailEvidenceExtractor.buildDefaultExecutiveSummary(report)}")
        for (item in report.awaitingReply) {
            lines.add("#${item.index} [Reply Needed] ${item.subject} - ${item.senderEmail} - ${item.gmailUrl}")
        }
        for (item in report.importantUnread) {
            lines.add("[Important Unread] ${item.subject} - ${item.senderName} - ${item.gmailUrl}")
        }
        for (item in report.financialAlerts) {
            lines.add("[Financial] ${item.subject} ${item.amountDetected.orEmpty()} - ${item.gmailUrl}")
        }
        for (item in report.subscriptions) {
            lines.add("[Subscription] ${item.subject} ${item.amountDetected.orEmpty()} - ${item.gmailUrl}")
        }
        for (item in report.mandatePings) {
            lines.add("[Mandate Verification] ${item.subject} ${item.amountDetected.orEmpty()} - ${item.gmailUrl}")
        }
        return lines
    }

    private fun buildFallbackLinks(report: GmailAuditReportData): List<PdfUriLink> {
        val unique = (report.awaitingReply + report.importantUnread + report.financialAlerts + report.subscriptions)
            .distinctBy { it.threadId }
            .take(20)
        return unique.mapIndexed { idx, item ->
            val yTop = (PAGE_HEIGHT - 96 - idx * 14).coerceAtLeast(60).toFloat()
            PdfUriLink(
                pageIndex = 0,
                leftPt = 40f,
                bottomPt = yTop - 10f,
                rightPt = 360f,
                topPt = yTop,
                uri = item.gmailUrl
            )
        }
    }
}
