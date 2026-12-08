package com.jarvis.assistant.ui.presentation

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.presentation.DeckPreset
import com.jarvis.assistant.presentation.DeckUndoStack
import com.jarvis.assistant.presentation.ElementAnimationType
import com.jarvis.assistant.presentation.PresentationAiEngine
import com.jarvis.assistant.presentation.PresentationDeck
import com.jarvis.assistant.presentation.PresentationPdfExporter
import com.jarvis.assistant.presentation.PresentationPptxExporter
import com.jarvis.assistant.presentation.PresentationWebRenderer
import com.jarvis.assistant.presentation.SlideElement
import com.jarvis.assistant.presentation.SlideElementKind
import com.jarvis.assistant.presentation.SlideSpec
import com.jarvis.assistant.presentation.SlideTransition
import com.jarvis.assistant.presentation.ThreeDModelType
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.StudioColors
import com.jarvis.assistant.ui.glass.StudioUiTheme
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * JARVIS Premium AI Presentation Studio.
 * Interactive Android Touch Workspace + Live WebGL (`three.min.js`) Stage + Animation Timeline +
 * 12 Slide Transitions + Editable Elements/Charts/Speaker Notes + `.pptx` & `.pdf` Exporters.
 */
class PresentationStudioActivity : AppCompatActivity() {

    private lateinit var aiEngine: PresentationAiEngine
    private lateinit var colors: StudioColors
    private lateinit var stageWebView: WebView
    private lateinit var thumbStrip: LinearLayout
    private lateinit var inspectorContainer: LinearLayout
    private lateinit var tvSlideHeading: TextView
    private lateinit var undoStack: DeckUndoStack

    private var currentSlideIdx = 0
    private var selectedElementId: String? = null
    private var editorTab = 0 // 0=Elements/Text, 1=Theme & 3D, 2=Transitions & Timeline, 3=Speaker Notes

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        val draftsDir = File(filesDir, "workspace/.jarvis_presentations")
        aiEngine = PresentationAiEngine(draftsDir)
        colors = StudioUiTheme.colors(this)
        val accent = colors.accent
        val secondary = colors.secondary

        val initialDeckId = intent.getStringExtra(EXTRA_DECK_ID)
        val initialTopic = intent.getStringExtra(EXTRA_TOPIC)?.trim()?.takeIf { it.isNotEmpty() }
        val loadedDeck = initialDeckId?.let { aiEngine.loadDraft(it) }
            ?: aiEngine.listDrafts().firstOrNull()
        val initialDraft = loadedDeck ?: kotlinx.coroutines.runBlocking {
            aiEngine.generateDeck(initialTopic ?: "Untitled Presentation", slideCount = 6)
        }
        undoStack = DeckUndoStack(initialDraft)

        val root = FrameLayout(this)
        root.addView(GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
        }

        // Top Toolbar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(topButton("←", colors.textPrimary) { finish() })
        tvSlideHeading = TextView(this).apply {
            textSize = 15f
            typeface = JarvisFonts.bold
            setTextColor(colors.textPrimary)
            maxLines = 1
        }
        topBar.addView(tvSlideHeading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(topButton("↶", colors.textPrimary) {
            if (undoStack.canUndo) {
                undoStack.undo()
                renderAll(reloadStage = true)
            }
        })
        topBar.addView(topButton("↷", colors.textPrimary) {
            if (undoStack.canRedo) {
                undoStack.redo()
                renderAll(reloadStage = true)
            }
        })
        topBar.addView(chip("+ AI Deck", secondary, colors.cardBg) { promptNewAiDeck() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(4f) })
        topBar.addView(chip("Export ▾", accent, ColorUtils.setAlphaComponent(accent, 36)) { showExportSheet() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
        col.addView(topBar)

        // 16:9 Live WebGL 3D Stage Card
        val stageFrame = FrameLayout(this).apply {
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 95), colors.cardBg, 16f, 1.1f, this@PresentationStudioActivity
            )
            setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
        }
        val stageHeightPx = ((resources.displayMetrics.widthPixels - dp(24f)) * 9f / 16f).toInt().coerceIn(dp(185f), dp(340f))
        stageWebView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            addJavascriptInterface(object {
                @JavascriptInterface
                fun onElementTapped(slideIdx: Int, elId: String) {
                    runOnUiThread {
                        currentSlideIdx = slideIdx.coerceIn(0, undoStack.current.slides.lastIndex)
                        selectedElementId = elId
                        editorTab = 0
                        renderInspector()
                    }
                }
            }, "PresentationBridge")
        }
        stageFrame.addView(stageWebView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        col.addView(stageFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stageHeightPx).apply {
            topMargin = dp(6f)
        })

        // Horizontal Slide Thumbnails & Quick Slide Ops
        val thumbScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        thumbStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(4f))
        }
        thumbScroll.addView(thumbStrip)
        col.addView(thumbScroll)

        // Editor Workspace Mode Tabs
        val modeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(2f), 0, dp(6f)) }
        listOf("Elements & Text", "Theme & 3D", "Transitions & Timeline", "Speaker Notes").forEachIndexed { idx, lbl ->
            modeRow.addView(chip(lbl, accent, colors.cardBg) {
                editorTab = idx
                renderInspector()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) })
        }
        modeScroll.addView(modeRow)
        col.addView(modeScroll)

        // Scrollable Workspace Inspector Body
        val inspScroll = ScrollView(this)
        inspectorContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        inspScroll.addView(inspectorContainer)
        col.addView(inspScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(col)
        setContentView(root)
        renderAll(reloadStage = true)
        if (loadedDeck == null && initialTopic != null) {
            lifecycleScope.launch {
                val aiFresh = withContext(Dispatchers.IO) {
                    aiEngine.generateDeck(initialTopic, slideCount = 7) { sys, usr ->
                        PresentationAiEngine.defaultAiComplete(this@PresentationStudioActivity, sys, usr)
                    }
                }
                if (aiFresh.slides != initialDraft.slides) {
                    currentSlideIdx = 0
                    selectedElementId = null
                    undoStack.push(aiFresh)
                    renderAll(reloadStage = true)
                }
            }
        }
    }

    private fun renderAll(reloadStage: Boolean) {
        val deck = undoStack.current
        currentSlideIdx = currentSlideIdx.coerceIn(0, (deck.slides.size - 1).coerceAtLeast(0))
        tvSlideHeading.text = "${deck.title} (${currentSlideIdx + 1}/${deck.slides.size})"
        aiEngine.saveDraft(deck)
        renderThumbnails()
        renderInspector()
        if (reloadStage) {
            val html = PresentationWebRenderer.buildStageHtml(deck, currentSlideIdx)
            stageWebView.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null)
        } else {
            stageWebView.evaluateJavascript("window.PresentationStage && window.PresentationStage.goToSlide($currentSlideIdx);", null)
        }
    }

    private fun renderThumbnails() {
        thumbStrip.removeAllViews()
        val accent = ThemeManager.getThemeAccentColor()
        val deck = undoStack.current
        deck.slides.forEachIndexed { idx, s ->
            val active = idx == currentSlideIdx
            val lbl = "${idx + 1}. ${s.title.take(16)}"
            thumbStrip.addView(
                chip(lbl, if (active) accent else colors.textSecondary, if (active) ColorUtils.setAlphaComponent(accent, 38) else colors.cardBg) {
                    currentSlideIdx = idx
                    selectedElementId = null
                    tvSlideHeading.text = "${deck.title} (${idx + 1}/${deck.slides.size})"
                    renderThumbnails()
                    renderInspector()
                    stageWebView.evaluateJavascript("window.PresentationStage && window.PresentationStage.goToSlide($idx);", null)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) }
            )
        }
        thumbStrip.addView(chip("+ Slide", ThemeManager.getThemeSuccessColor(), colors.cardBg) { addNewSlide() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(4f) })
    }

    private fun renderInspector() {
        inspectorContainer.removeAllViews()
        val deck = undoStack.current
        val slide = deck.slides.getOrNull(currentSlideIdx) ?: return
        when (editorTab) {
            0 -> renderElementsTab(deck, slide)
            1 -> renderThemeAnd3dTab(deck, slide)
            2 -> renderTimelineTab(deck, slide)
            3 -> renderNotesTab(deck, slide)
        }
    }

    private fun renderElementsTab(deck: PresentationDeck, slide: SlideSpec) {
        val card = inspCard()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(chip("Edit Slide Title", ThemeManager.getThemeAccentColor(), colors.bg) { editSlideTitle(slide) },
            LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(6f) })
        row.addView(chip("Duplicate Slide", ThemeManager.getThemeSecondaryColor(), colors.bg) { duplicateSlide(slide) },
            LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(6f) })
        if (deck.slides.size > 1) {
            row.addView(chip("Delete", ThemeManager.getThemeWarningColor(), colors.bg) { deleteCurrentSlide() },
                LinearLayout.LayoutParams(0, dp(48f), 1f))
        }
        card.addView(row)
        inspectorContainer.addView(card)

        // Tap-to-edit elements list
        slide.elements.forEachIndexed { idx, el ->
            val elCard = inspCard(highlighted = el.id == selectedElementId)
            val summary = when (el.kind) {
                SlideElementKind.HEADING, SlideElementKind.SUBTITLE, SlideElementKind.BODY -> el.text
                SlideElementKind.BULLETS -> "${el.bullets.size} bullets: ${el.bullets.firstOrNull().orEmpty()}"
                SlideElementKind.METRIC_CARD -> "${el.metricValue} — ${el.title}"
                SlideElementKind.CHART -> "Chart: ${el.chart?.title ?: el.title}"
                SlideElementKind.TABLE -> "Table: ${el.table?.rows?.size ?: 0} rows"
                SlideElementKind.THREE_D_SCENE -> "3D WebGL: ${el.threeDType.label}"
                SlideElementKind.IMAGE -> "Image: ${el.imagePath ?: "attached"}"
            }
            elCard.addView(TextView(this).apply {
                text = "[${idx + 1}] ${el.kind.name} · x=${el.xPct.toInt()}% y=${el.yPct.toInt()}%\n${summary.take(120)}"
                textSize = 12.5f
                setTextColor(colors.textPrimary)
            })
            val ops = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6f), 0, 0) }
            ops.addView(chip("Edit Text", ThemeManager.getThemeAccentColor(), colors.bg) { editElementContent(el) },
                LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
            ops.addView(chip("↑ Y-", colors.textPrimary, colors.bg) { nudgeElement(el, 0f, -4f) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(4f) })
            ops.addView(chip("↓ Y+", colors.textPrimary, colors.bg) { nudgeElement(el, 0f, 4f) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(4f) })
            ops.addView(chip("Anim", ThemeManager.getThemeSecondaryColor(), colors.bg) { pickElementAnim(el) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
            elCard.addView(ops)
            inspectorContainer.addView(elCard)
        }
    }

    private fun renderThemeAnd3dTab(deck: PresentationDeck, slide: SlideSpec) {
        val themeCard = inspCard()
        themeCard.addView(TextView(this).apply {
            text = "Deck Design Preset (Active: ${deck.preset.displayName})"
            setTextColor(colors.textPrimary)
            typeface = JarvisFonts.bold
            textSize = 14f
        })
        themeCard.addView(chip("Switch Color & Typography Preset", ThemeManager.getThemeAccentColor(), colors.bg) {
            val presets = DeckPreset.entries
            val sel = presets.indexOf(deck.preset).coerceAtLeast(0)
            StudioUiTheme.choice(this, "DECK DESIGN", "Choose Theme Preset", presets.map { it.displayName }, sel) { idx ->
                commitDeck(deck.copy(preset = presets[idx]))
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(8f) })
        inspectorContainer.addView(themeCard)

        val card3d = inspCard()
        card3d.addView(TextView(this).apply {
            text = "3D WebGL Scene Engine (three.min.js): ${slide.threeDModel.label}"
            setTextColor(colors.textPrimary)
            typeface = JarvisFonts.bold
            textSize = 14f
        })
        card3d.addView(chip("Select Interactive 3D Model", ThemeManager.getThemeSecondaryColor(), colors.bg) {
            val models = ThreeDModelType.entries
            val sel = models.indexOf(slide.threeDModel).coerceAtLeast(0)
            StudioUiTheme.choice(this, "3D SCENE", "Select 3D WebGL Object", models.map { it.label }, sel) { idx ->
                val model = models[idx]
                updateCurrentSlide { s ->
                    val hasScene = s.elements.any { it.kind == SlideElementKind.THREE_D_SCENE }
                    val newEls = if (model == ThreeDModelType.NONE) {
                        s.elements.filterNot { it.kind == SlideElementKind.THREE_D_SCENE }
                    } else if (hasScene) {
                        s.elements.map { if (it.kind == SlideElementKind.THREE_D_SCENE) it.copy(threeDType = model, title = model.label) else it }
                    } else {
                        s.elements + SlideElement("${s.id}_3d", SlideElementKind.THREE_D_SCENE, 60f, 18f, 35f, 65f, title = model.label, threeDType = model)
                    }
                    s.copy(threeDModel = model, elements = newEls)
                }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(8f) })

        card3d.addView(chip("Capture 3D Canvas Snapshot for PPTX/PDF", ThemeManager.getThemeSuccessColor(), colors.bg) {
            capture3dSnapshotForCurrentSlide()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(8f) })
        inspectorContainer.addView(card3d)
    }

    private fun renderTimelineTab(deck: PresentationDeck, slide: SlideSpec) {
        val card = inspCard()
        card.addView(TextView(this).apply {
            text = "Slide Transition: ${slide.transition.label} (12 Studio Effects)"
            setTextColor(colors.textPrimary)
            typeface = JarvisFonts.bold
            textSize = 14f
        })
        card.addView(chip("Choose Slide Transition", ThemeManager.getThemeAccentColor(), colors.bg) {
            val transitions = SlideTransition.entries
            val sel = transitions.indexOf(slide.transition).coerceAtLeast(0)
            StudioUiTheme.choice(this, "TRANSITIONS", "Choose Slide Transition", transitions.map { "${it.label} (${it.pptxTag})" }, sel) { idx ->
                updateCurrentSlide { it.copy(transition = transitions[idx]) }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(8f); bottomMargin = dp(10f) })

        card.addView(TextView(this).apply {
            text = "Animation Timeline Scrub (0 ms — 1500 ms)"
            setTextColor(colors.textSecondary)
            textSize = 12f
        })
        val scrubber = SeekBar(this).apply {
            max = 1500
            progress = 1500
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) stageWebView.evaluateJavascript("window.PresentationStage && window.PresentationStage.seekTimelineMs($progress);", null)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        card.addView(scrubber)
        slide.elements.sortedBy { it.animation.delayMs }.forEach { el ->
            card.addView(TextView(this).apply {
                text = "• ${el.kind.name}: ${el.animation.type.label} @ ${el.animation.delayMs}ms (dur ${el.animation.durationMs}ms)"
                textSize = 11.5f
                setTextColor(colors.textPrimary)
                setPadding(0, dp(4f), 0, dp(4f))
            })
        }
        inspectorContainer.addView(card)
    }

    private fun renderNotesTab(deck: PresentationDeck, slide: SlideSpec) {
        val card = inspCard()
        card.addView(TextView(this).apply {
            text = "Presenter Speaker Notes (Exported directly into PPTX notesSlides)"
            setTextColor(colors.textPrimary)
            typeface = JarvisFonts.bold
            textSize = 14f
        })
        val et = EditText(this).apply {
            setText(slide.speakerNotes)
            minLines = 4
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            hint = "Enter speaking notes for Slide ${currentSlideIdx + 1}..."
        }
        card.addView(et)
        card.addView(chip("Save Speaker Notes", ThemeManager.getThemeAccentColor(), colors.bg) {
            updateCurrentSlide { it.copy(speakerNotes = et.text?.toString().orEmpty().trim()) }
            Toast.makeText(this, "Speaker notes saved", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(8f) })
        inspectorContainer.addView(card)
    }

    private fun capture3dSnapshotForCurrentSlide() {
        stageWebView.evaluateJavascript("window.PresentationStage && window.PresentationStage.capture3dPng()") { raw ->
            val clean = raw?.trim('"').orEmpty()
            val b64 = clean.substringAfter("base64,", "")
            if (b64.isBlank()) {
                Toast.makeText(this, "No active WebGL frame ready yet", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            lifecycleScope.launch {
                val out = withContext(Dispatchers.IO) {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    val dir = File(filesDir, "workspace/.jarvis_presentations/snapshots").apply { mkdirs() }
                    val file = File(dir, "${undoStack.current.id}_s${currentSlideIdx + 1}.png")
                    file.writeBytes(bytes)
                    file
                }
                updateCurrentSlide(reload = false) { it.copy(captured3dSnapshotPath = out.absolutePath) }
                Toast.makeText(this@PresentationStudioActivity, "Captured 3D snapshot -> embedded in PPTX/PDF!", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showExportSheet() {
        val labels = listOf(
            "Export Editable PowerPoint (.pptx)",
            "Export Multi-Page Vector PDF (.pdf)",
            "Export .pptx & Deliver to ChatBox"
        )
        StudioUiTheme.choice(this, "EXPORT STUDIO", "Export Presentation", labels) { which ->
            val deck = undoStack.current
            val outDir = File(filesDir, "workspace/presentations").apply { mkdirs() }
            lifecycleScope.launch {
                when (which) {
                    0 -> {
                        val file = File(outDir, "${deck.id}.pptx")
                        val rpt = withContext(Dispatchers.IO) { PresentationPptxExporter.exportToFile(deck, file) }
                        Toast.makeText(this@PresentationStudioActivity, "Exported ${file.name} (${rpt.slideCount} slides)", Toast.LENGTH_LONG).show()
                    }
                    1 -> {
                        val file = File(outDir, "${deck.id}.pdf")
                        withContext(Dispatchers.IO) { PresentationPdfExporter.exportToFile(deck, file) }
                        Toast.makeText(this@PresentationStudioActivity, "Exported ${file.name}", Toast.LENGTH_LONG).show()
                    }
                    2 -> {
                        val file = File(outDir, "${deck.id}.pptx")
                        withContext(Dispatchers.IO) { PresentationPptxExporter.exportToFile(deck, file) }
                        JarvisApp.instance.chatRepository.addTurn(
                            "Presentation Studio: ${deck.title}",
                            "Generated & exported **${deck.title}** (${deck.slides.size} slides) to `${file.name}`."
                        )
                        Toast.makeText(this@PresentationStudioActivity, "Delivered to ChatBox!", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun promptNewAiDeck() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val etTopic = EditText(this).apply {
            hint = "Presentation topic or title (e.g. Solar Microgrids in Assam)"
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
        }
        val etNotes = EditText(this).apply {
            hint = "Optional: paste real facts, bullet points, or verified numbers (label: value)"
            minLines = 3
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
        }
        box.addView(etTopic)
        box.addView(etNotes)
        StudioUiTheme.promptView(this, "AI STUDIO", "Create Real Content Deck", null, box, "Generate Deck", "Cancel") {
            val t = etTopic.text?.toString().orEmpty().trim()
            val notes = etNotes.text?.toString().orEmpty().trim()
            val combined = if (notes.isNotEmpty()) "$t\n\nSource notes / data:\n$notes" else t
            if (combined.isNotEmpty()) {
                Toast.makeText(this, "Generating grounded presentation…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val fresh = withContext(Dispatchers.IO) {
                        aiEngine.generateDeck(combined, slideCount = 7) { sys, usr ->
                            PresentationAiEngine.defaultAiComplete(this@PresentationStudioActivity, sys, usr)
                        }
                    }
                    currentSlideIdx = 0
                    selectedElementId = null
                    undoStack.push(fresh)
                    renderAll(reloadStage = true)
                }
            }
        }
    }

    private fun editSlideTitle(slide: SlideSpec) {
        val et = EditText(this).apply { setText(slide.title); setTextColor(colors.textPrimary) }
        StudioUiTheme.promptView(this, "EDIT SLIDE", "Edit Slide Title", null, et, "Update", "Cancel") {
            val next = et.text?.toString().orEmpty().trim()
            if (next.isNotBlank()) {
                updateCurrentSlide { s ->
                    s.copy(
                        title = next,
                        elements = s.elements.map { if (it.kind == SlideElementKind.HEADING) it.copy(title = next, text = next) else it }
                    )
                }
            }
        }
    }

    private fun editElementContent(el: SlideElement) {
        val et = EditText(this).apply {
            setText(if (el.kind == SlideElementKind.BULLETS) el.bullets.joinToString("\n") else el.text.ifBlank { el.metricValue })
            minLines = 3
            setTextColor(colors.textPrimary)
        }
        StudioUiTheme.promptView(this, "EDIT ELEMENT", "Edit ${el.kind.name}", null, et, "Apply", "Cancel") {
            val raw = et.text?.toString().orEmpty()
            updateCurrentSlide { s ->
                s.copy(elements = s.elements.map { cur ->
                    if (cur.id != el.id) cur
                    else when (cur.kind) {
                        SlideElementKind.BULLETS -> cur.copy(bullets = raw.lines().map { it.trim() }.filter { it.isNotEmpty() })
                        SlideElementKind.METRIC_CARD -> cur.copy(metricValue = raw.trim())
                        else -> cur.copy(text = raw.trim(), title = raw.trim())
                    }
                })
            }
        }
    }

    private fun nudgeElement(el: SlideElement, dx: Float, dy: Float) {
        updateCurrentSlide { s ->
            s.copy(elements = s.elements.map { cur ->
                if (cur.id == el.id) cur.copy(
                    xPct = (cur.xPct + dx).coerceIn(2f, 80f),
                    yPct = (cur.yPct + dy).coerceIn(4f, 82f)
                ) else cur
            })
        }
    }

    private fun pickElementAnim(el: SlideElement) {
        val types = ElementAnimationType.entries
        val sel = types.indexOf(el.animation.type).coerceAtLeast(0)
        StudioUiTheme.choice(this, "MOTION TRACK", "Element Entrance Effect", types.map { it.label }, sel) { idx ->
            val animType = types[idx]
            updateCurrentSlide { s ->
                s.copy(elements = s.elements.map { cur ->
                    if (cur.id == el.id) cur.copy(animation = cur.animation.copy(type = animType)) else cur
                })
            }
        }
    }

    private fun addNewSlide() {
        val deck = undoStack.current
        val nextNum = deck.slides.size + 1
        val created = SlideSpec(
            id = "slide_${System.currentTimeMillis()}",
            title = "New Insight Slide $nextNum",
            subtitle = "Custom section added in Presentation Studio",
            elements = listOf(
                SlideElement("el_${nextNum}_h", SlideElementKind.HEADING, 6f, 10f, 88f, 14f, "New Insight Slide $nextNum", "New Insight Slide $nextNum"),
                SlideElement("el_${nextNum}_b", SlideElementKind.BULLETS, 6f, 32f, 88f, 54f, bullets = listOf("Tap to edit bullet 1", "Tap to edit bullet 2"))
            ),
            speakerNotes = "Custom slide speaking notes."
        )
        currentSlideIdx = deck.slides.size
        commitDeck(deck.copy(slides = deck.slides + created))
    }

    private fun duplicateSlide(slide: SlideSpec) {
        val deck = undoStack.current
        val copySlide = slide.copy(id = "slide_copy_${System.currentTimeMillis()}", title = "${slide.title} (Copy)")
        val list = deck.slides.toMutableList()
        list.add((currentSlideIdx + 1).coerceAtMost(list.size), copySlide)
        currentSlideIdx += 1
        commitDeck(deck.copy(slides = list))
    }

    private fun deleteCurrentSlide() {
        val deck = undoStack.current
        if (deck.slides.size <= 1) return
        val list = deck.slides.toMutableList().also { it.removeAt(currentSlideIdx) }
        currentSlideIdx = currentSlideIdx.coerceAtMost(list.lastIndex)
        commitDeck(deck.copy(slides = list))
    }

    private fun updateCurrentSlide(reload: Boolean = true, transform: (SlideSpec) -> SlideSpec) {
        val deck = undoStack.current
        val updated = deck.slides.mapIndexed { i, s -> if (i == currentSlideIdx) transform(s) else s }
        commitDeck(deck.copy(slides = updated), reload)
    }

    private fun commitDeck(next: PresentationDeck, reload: Boolean = true) {
        undoStack.push(next)
        renderAll(reloadStage = reload)
    }

    private fun inspCard(highlighted: Boolean = false): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        val border = if (highlighted) ThemeManager.getThemeAccentColor() else ColorUtils.setAlphaComponent(ThemeManager.getThemeAccentColor(), 65)
        background = ThemeManager.createDynamicCardDrawable(border, colors.cardBg, 14f, if (highlighted) 1.5f else 1f, this@PresentationStudioActivity)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f) }
    }

    private fun topButton(label: String, tint: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 17f; gravity = Gravity.CENTER
        minWidth = dp(48f); minHeight = dp(48f); setTextColor(tint)
        setOnClickListener { ViewSprings.pop(it, 1f, 0.92f); onClick() }
    }

    private fun chip(label: String, textColor: Int, fillColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 11.5f; gravity = Gravity.CENTER
        minWidth = dp(48f); minHeight = dp(48f); setPadding(dp(11f), dp(4f), dp(11f), dp(4f))
        setTextColor(textColor); typeface = JarvisFonts.medium
        background = ThemeManager.createDynamicCardDrawable(ColorUtils.setAlphaComponent(textColor, 85), fillColor, 14f, 1f, this@PresentationStudioActivity)
        setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
    }

    override fun onDestroy() {
        if (::stageWebView.isInitialized) runCatching { stageWebView.destroy() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_DECK_ID = "deck_id"
        const val EXTRA_TOPIC = "topic"

        fun launch(context: Context, deckId: String? = null, topic: String? = null) {
            val i = Intent(context, PresentationStudioActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                deckId?.let { putExtra(EXTRA_DECK_ID, it) }
                topic?.let { putExtra(EXTRA_TOPIC, it) }
            }
            context.startActivity(i)
        }
    }
}
