package com.jarvis.assistant.ui.weather

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.jarvis.assistant.ui.clay.ClayBottomSheetDialog as BottomSheetDialog
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.PollenReport
import com.jarvis.assistant.util.Sky
import com.jarvis.assistant.util.ThemeManager
import com.jarvis.assistant.util.WeatherAlert
import com.jarvis.assistant.util.WeatherKeys
import com.jarvis.assistant.util.WeatherReport
import com.jarvis.assistant.util.WeatherRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Theme-synchronised bottom sheets and dialogs for [WeatherActivity]:
 * telemetry explainers, location search & saved places, full customization + Sky Lab,
 * Jarvis AI Weather Analyst, and optional API key setup.
 */
internal class WeatherSheets(
    private val act: WeatherActivity,
    private val cfg: WeatherSettings,
    private val scope: LifecycleCoroutineScope,
    private val paletteProvider: () -> WeatherTheme.Palette,
    private val hapticFn: (View) -> Unit
) {

    private fun px(v: Float): Int = WeatherTheme.px(act, v)
    private fun dpf(v: Float): Float = WeatherTheme.dp(act, v)

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun View.springPress(downScale: Float = 0.95f) {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> ViewSprings.pop(v, 1f, downScale, stiffness = 520f, ratio = 0.7f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> ViewSprings.pop(v, v.scaleX, 1f)
            }
            false
        }
    }

    private fun sheetText(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false
    ) = TextView(act).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) WFonts.bold(act) else WFonts.regular(act)
        gravity = Gravity.START
    }

    private fun sheetSectionLabel(text: String, pal: WeatherTheme.Palette) =
        sheetText(text, 11f, pal.sheetInkSecondary, bold = true).apply {
            letterSpacing = 0.1f
            setPadding(0, px(16f), 0, px(6f))
        }

    private fun sheetButton(
        text: String,
        pal: WeatherTheme.Palette,
        primary: Boolean = false,
        glyph: Glyph? = null,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = px(44f)
        setPadding(px(16f), px(10f), px(16f), px(10f))
        background = if (primary) {
            WeatherTheme.badgeDrawable(act, pal, 18f)
        } else {
            WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 18f)
        }
        val ink = if (primary) pal.onAccent else pal.sheetInkPrimary
        if (glyph != null) {
            addView(IconView(act, glyph, if (primary) pal.onAccent else pal.accent), px(18f), px(18f))
        }
        addView(TextView(act).apply {
            this.text = text
            textSize = 14f
            setTextColor(ink)
            typeface = WFonts.bold(act)
            if (glyph != null) setPadding(px(8f), 0, 0, 0)
        })
        setOnClickListener { hapticFn(it); onClick() }
        springPress()
    }

    private fun sheetChipRow(
        options: List<String>,
        selected: Int,
        pal: WeatherTheme.Palette,
        onSelect: (Int) -> Unit
    ): FlowWrapLayout = FlowWrapLayout(act, 8f, 8f).apply {
        val views = ArrayList<TextView>(options.size)
        fun restyle(sel: Int) {
            views.forEachIndexed { idx, tv ->
                val on = idx == sel
                tv.background = if (on) {
                    WeatherTheme.badgeDrawable(act, pal, 16f)
                } else {
                    WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 16f)
                }
                tv.setTextColor(if (on) pal.onAccent else pal.sheetInkPrimary)
                tv.typeface = if (on) WFonts.bold(act) else WFonts.medium(act)
            }
        }
        options.forEachIndexed { idx, label ->
            val tv = TextView(act).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                minimumHeight = px(44f)
                minimumWidth = px(44f)
                setPadding(px(14f), px(8f), px(14f), px(8f))
                setOnClickListener {
                    hapticFn(it)
                    restyle(idx)
                    onSelect(idx)
                }
                springPress()
            }
            views += tv
            addView(tv)
        }
        restyle(selected.coerceIn(0, (options.size - 1).coerceAtLeast(0)))
    }

    private fun openSheet(build: (LinearLayout, BottomSheetDialog, WeatherTheme.Palette) -> Unit): BottomSheetDialog {
        val pal = paletteProvider()
        val dlg = BottomSheetDialog(act)
        val r = dpf(28f)
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20f), px(12f), px(20f), px(28f))
            background = GradientDrawable().apply {
                setColor(pal.sheetSurface)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(px(1f), pal.sheetBorder)
            }
        }
        val handle = View(act).apply {
            background = WeatherTheme.pillDrawable(act, WeatherTheme.alpha(pal.sheetInkSecondary, 0.42f), Color.TRANSPARENT, 3f)
        }
        col.addView(handle, LinearLayout.LayoutParams(px(42f), px(4f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = px(14f)
        })
        build(col, dlg, pal)
        for (i in 1 until col.childCount) col.getChildAt(i).alpha = 0f
        dlg.setContentView(ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(col)
        })
        dlg.setOnShowListener {
            val sh = dlg.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            sh?.setBackgroundColor(Color.TRANSPARENT)
            sh?.let {
                BottomSheetBehavior.from(it).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
            for (i in 1 until col.childCount) {
                val ch = col.getChildAt(i)
                ch.translationY = dpf(24f)
                ch.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(90L + i * 35L)
                    .setDuration(420L)
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .start()
            }
        }
        dlg.show()
        return dlg
    }

    fun showInfo(title: String, value: String, body: String) {
        openSheet { col, dlg, pal ->
            col.addView(sheetText(title, 20f, pal.sheetInkPrimary, bold = true))
            col.addView(sheetText(value, 15f, pal.accent, bold = true).apply { setPadding(0, px(6f), 0, px(10f)) })
            col.addView(sheetText(body, 15f, pal.sheetInkSecondary).apply { setLineSpacing(0f, 1.24f) })
            col.addView(sheetButton("Got it", pal, primary = false) { dlg.dismiss() }.apply {
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(18f) }
            })
        }
    }

    fun showLocationSheet(
        currentCity: String?,
        onSelectDevice: () -> Unit,
        onSelectPlace: (name: String, lat: Double, lon: Double) -> Unit,
        onSavedChanged: () -> Unit
    ) {
        openSheet { col, dlg, pal ->
            col.addView(sheetText("Location", 21f, pal.sheetInkPrimary, bold = true).apply {
                setPadding(0, 0, 0, px(12f))
            })
            val input = EditText(act).apply {
                hint = "Search city, region or airport"
                setHintTextColor(WeatherTheme.alpha(pal.sheetInkSecondary, 0.72f))
                setTextColor(pal.sheetInkPrimary)
                textSize = 15f
                minimumHeight = px(48f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setSingleLine()
                setPadding(px(16f), px(12f), px(16f), px(12f))
                background = WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 16f)
            }
            col.addView(input, MATCH_PARENT, WRAP_CONTENT)
            val list = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, px(12f), 0, 0)
            }
            col.addView(list)

            fun rowView(
                title: String,
                sub: String?,
                glyph: Glyph,
                active: Boolean,
                onClick: () -> Unit,
                onRemove: (() -> Unit)? = null
            ): View = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(52f)
                setPadding(px(12f), px(10f), px(10f), px(10f))
                background = WeatherTheme.pillDrawable(
                    act,
                    if (active) WeatherTheme.alpha(pal.accent, 0.14f) else pal.sheetCardFill,
                    if (active) pal.accent else pal.sheetBorder,
                    16f
                )
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(8f) }
                addView(IconView(act, glyph, pal.accent), px(26f), px(26f))
                addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(px(12f), 0, px(8f), 0)
                    addView(sheetText(title, 15f, pal.sheetInkPrimary, bold = true))
                    if (!sub.isNullOrBlank()) {
                        addView(sheetText(sub, 12f, pal.sheetInkSecondary))
                    }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                if (onRemove != null) {
                    addView(IconView(act, Glyph.CLOSE, pal.sheetInkSecondary).apply {
                        contentDescription = "Remove $title"
                        setPadding(px(10f), px(10f), px(10f), px(10f))
                        setOnClickListener {
                            hapticFn(it)
                            onRemove()
                        }
                        springPress(0.88f)
                    }, px(44f), px(44f))
                }
                setOnClickListener { hapticFn(it); onClick() }
                springPress(0.98f)
            }

            fun showDefault() {
                list.removeAllViews()
                list.addView(
                    rowView(
                        title = "Use current GPS location",
                        sub = if (cfg.placeName == null) "Active • ${currentCity ?: "Device location"}" else "Automatic local forecast",
                        glyph = Glyph.PIN,
                        active = cfg.placeName == null,
                        onClick = { dlg.dismiss(); onSelectDevice() }
                    )
                )
                val saved = cfg.saved()
                if (saved.isNotEmpty()) {
                    list.addView(sheetSectionLabel("SAVED PLACES", pal))
                    saved.forEach { s ->
                        val isActive = cfg.placeName.equals(s.name, ignoreCase = true)
                        list.addView(
                            rowView(
                                title = s.name,
                                sub = "${"%.2f".format(s.lat)}, ${"%.2f".format(s.lon)}",
                                glyph = Glyph.STAR_FILLED,
                                active = isActive,
                                onClick = {
                                    cfg.usePlace(s.name, s.lat, s.lon)
                                    dlg.dismiss()
                                    onSelectPlace(s.name, s.lat, s.lon)
                                },
                                onRemove = {
                                    cfg.removeSaved(s.name)
                                    showDefault()
                                    onSavedChanged()
                                }
                            )
                        )
                    }
                }
            }

            showDefault()
            var searchJob: Job? = null
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchJob?.cancel()
                    val q = s?.toString().orEmpty().trim()
                    if (q.length < 2) {
                        showDefault()
                        return
                    }
                    searchJob = scope.launch {
                        delay(300L)
                        val results = WeatherRepository.search(q)
                        list.removeAllViews()
                        if (results.isEmpty()) {
                            list.addView(sheetText("No matching places found.", 14f, pal.sheetInkSecondary).apply {
                                setPadding(px(4f), px(12f), 0, 0)
                            })
                        } else {
                            results.forEach { p ->
                                val admin = listOf(p.admin, p.country).filter { it.isNotBlank() }.joinToString(", ")
                                list.addView(
                                    rowView(
                                        title = p.name,
                                        sub = admin,
                                        glyph = Glyph.SEARCH,
                                        active = false,
                                        onClick = {
                                            cfg.usePlace(p.name, p.lat, p.lon)
                                            dlg.dismiss()
                                            onSelectPlace(p.name, p.lat, p.lon)
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
            })
        }
    }

    fun showCustomizeSheet(
        previewSky: Sky?,
        previewPhase: WeatherSceneView.Phase?,
        onPreviewChange: (Sky?, WeatherSceneView.Phase?) -> Unit,
        onReRender: (animate: Boolean) -> Unit,
        onAnimationSettingChanged: (Boolean) -> Unit
    ) {
        openSheet { col, dlg, pal ->
            col.addView(sheetText("Customize Weather", 21f, pal.sheetInkPrimary, bold = true))
            col.addView(sheetText("All units, cards & sky visuals sync with your active Jarvis theme.", 13f, pal.sheetInkSecondary).apply {
                setPadding(0, px(4f), 0, px(4f))
            })

            fun optionRow(title: String, opts: List<String>, sel: Int, onSel: (Int) -> Unit) = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, px(6f), 0, px(6f))
                addView(sheetText(title, 14f, pal.sheetInkPrimary, bold = true).apply { setPadding(0, 0, 0, px(6f)) })
                addView(sheetChipRow(opts, sel, pal, onSel))
            }

            @Suppress("UseSwitchCompatOrMaterialCode")
            fun switchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(48f)
                setPadding(0, px(6f), 0, px(4f))
                addView(sheetText(title, 15f, pal.sheetInkPrimary).apply { setPadding(0, 0, px(8f), 0) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(Switch(act).apply {
                    isChecked = checked
                    minimumHeight = px(44f)
                    ThemeManager.tintSwitch(this, pal.accent)
                    setOnCheckedChangeListener { v, on ->
                        hapticFn(v)
                        onChange(on)
                    }
                })
            }

            col.addView(sheetSectionLabel("UNITS", pal))
            col.addView(optionRow("Temperature", listOf("\u00B0C", "\u00B0F"), if (cfg.fahrenheit) 1 else 0) {
                cfg.fahrenheit = it == 1
                onReRender(false)
            })
            col.addView(optionRow("Wind speed", WeatherSettings.WIND_UNITS.toList(), cfg.windUnit) {
                cfg.windUnit = it
                onReRender(false)
            })
            col.addView(optionRow("Pressure", WeatherSettings.PRESSURE_UNITS.toList(), cfg.pressureUnit) {
                cfg.pressureUnit = it
                onReRender(false)
            })
            col.addView(optionRow("Precipitation", WeatherSettings.PRECIP_UNITS.toList(), if (cfg.precipInch) 1 else 0) {
                cfg.precipInch = it == 1
                onReRender(false)
            })
            col.addView(optionRow("Clock format", listOf("12-hour", "24-hour"), if (cfg.clock24) 1 else 0) {
                cfg.clock24 = it == 1
                onReRender(false)
            })

            col.addView(sheetSectionLabel("APPEARANCE & MOTION", pal))
            col.addView(sheetText("Accent sync", 14f, pal.sheetInkPrimary, bold = true).apply { setPadding(0, px(4f), 0, px(6f)) })
            val swatchWrap = FlowWrapLayout(act, 10f, 8f)
            WeatherSettings.ACCENT_NAMES.forEachIndexed { idx, name ->
                val swCol = WeatherTheme.resolveAccent(act, idx)
                val selected = idx == cfg.accentIndex
                val pill = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = px(44f)
                    setPadding(px(10f), px(6f), px(12f), px(6f))
                    background = WeatherTheme.pillDrawable(
                        act,
                        if (selected) WeatherTheme.alpha(swCol, 0.22f) else pal.sheetCardFill,
                        if (selected) swCol else pal.sheetBorder,
                        22f
                    )
                    addView(View(act).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(swCol)
                            if (selected) setStroke(px(2f), pal.sheetInkPrimary)
                        }
                    }, px(18f), px(18f))
                    addView(sheetText(name, 12f, pal.sheetInkPrimary, bold = selected).apply {
                        setPadding(px(6f), 0, 0, 0)
                    })
                    setOnClickListener {
                        hapticFn(it)
                        cfg.accentIndex = idx
                        dlg.dismiss()
                        onReRender(false)
                        showCustomizeSheet(previewSky, previewPhase, onPreviewChange, onReRender, onAnimationSettingChanged)
                    }
                    springPress()
                }
                swatchWrap.addView(pill)
            }
            col.addView(swatchWrap)

            col.addView(switchRow("Animated atmospheric sky", cfg.animated) {
                cfg.animated = it
                onAnimationSettingChanged(it)
            })
            col.addView(switchRow("3D device tilt parallax", cfg.tiltParallax) {
                cfg.tiltParallax = it
                onAnimationSettingChanged(cfg.animated)
            })
            col.addView(switchRow("Tactile haptics", cfg.haptics) {
                cfg.haptics = it
            })

            col.addView(sheetText("Card opacity (${cfg.panel}%)", 14f, pal.sheetInkPrimary, bold = true).apply {
                setPadding(0, px(10f), 0, px(4f))
            }.also { lbl ->
                col.addView(SeekBar(act).apply {
                    max = 100
                    progress = cfg.panel
                    minimumHeight = px(44f)
                    progressDrawable?.colorFilter = PorterDuffColorFilter(pal.accent, PorterDuff.Mode.SRC_IN)
                    thumb?.colorFilter = PorterDuffColorFilter(pal.accent, PorterDuff.Mode.SRC_IN)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                            lbl.text = "Card opacity ($p%)"
                        }
                        override fun onStartTrackingTouch(s: SeekBar?) {}
                        override fun onStopTrackingTouch(s: SeekBar?) {
                            cfg.panel = progress
                            onReRender(false)
                        }
                    })
                })
            })

            // Sky Lab Preview
            col.addView(sheetSectionLabel("SKY LAB  \u2022  LIVE ANIMATION PREVIEW", pal))
            val skyLabels = listOf("Live", "Clear", "Cloudy", "Rain", "Storm", "Snow", "Fog")
            val skyValues = listOf<Sky?>(null, Sky.CLEAR, Sky.CLOUDY, Sky.RAIN, Sky.STORM, Sky.SNOW, Sky.FOG)
            val skyIdx = skyValues.indexOf(previewSky).coerceAtLeast(0)
            col.addView(sheetChipRow(skyLabels, skyIdx, pal) { i ->
                val chosenSky = skyValues[i]
                val chosenPhase = if (chosenSky == null) null else (previewPhase ?: WeatherSceneView.Phase.NIGHT)
                onPreviewChange(chosenSky, chosenPhase)
            })
            val phaseLabels = listOf("Real", "Dawn", "Day", "Dusk", "Night")
            val phaseValues = listOf<WeatherSceneView.Phase?>(
                null,
                WeatherSceneView.Phase.DAWN,
                WeatherSceneView.Phase.DAY,
                WeatherSceneView.Phase.DUSK,
                WeatherSceneView.Phase.NIGHT
            )
            val phaseIdx = phaseValues.indexOf(previewPhase).coerceAtLeast(0)
            col.addView(LinearLayout(act).apply { setPadding(0, px(8f), 0, 0) }.also {
                it.addView(sheetChipRow(phaseLabels, phaseIdx, pal) { i ->
                    val chosenPhase = phaseValues[i]
                    val chosenSky = if (chosenPhase == null && previewSky == null) null else (previewSky ?: Sky.CLEAR)
                    onPreviewChange(if (chosenPhase == null && previewSky == null) null else chosenSky, chosenPhase)
                })
            })

            // Cards show/hide & reorder
            col.addView(sheetSectionLabel("DASHBOARD CARDS  \u2022  REORDER & TOGGLE", pal))
            val cardsList = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            col.addView(cardsList)

            fun rebuildCardRows() {
                cardsList.removeAllViews()
                val hidden = cfg.hidden()
                val ord = cfg.order()
                ord.forEachIndexed { idx, s ->
                    val visible = s.id !in hidden
                    val row = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = px(48f)
                        setPadding(px(10f), px(4f), px(6f), px(4f))
                        background = WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 14f)
                        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(6f) }
                    }
                    row.addView(
                        sheetText(
                            s.title,
                            14f,
                            if (visible) pal.sheetInkPrimary else WeatherTheme.alpha(pal.sheetInkSecondary, 0.55f),
                            bold = visible
                        ),
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                    )
                    row.addView(IconView(act, Glyph.UP, if (idx == 0) WeatherTheme.alpha(pal.sheetInkSecondary, 0.35f) else pal.sheetInkPrimary).apply {
                        contentDescription = "Move ${s.title} up"
                        setOnClickListener {
                            hapticFn(it)
                            cfg.move(s, -1)
                            rebuildCardRows()
                            onReRender(false)
                        }
                        springPress(0.88f)
                    }, px(44f), px(44f))
                    row.addView(IconView(act, Glyph.DOWN, if (idx == ord.lastIndex) WeatherTheme.alpha(pal.sheetInkSecondary, 0.35f) else pal.sheetInkPrimary).apply {
                        contentDescription = "Move ${s.title} down"
                        setOnClickListener {
                            hapticFn(it)
                            cfg.move(s, 1)
                            rebuildCardRows()
                            onReRender(false)
                        }
                        springPress(0.88f)
                    }, px(44f), px(44f))
                    @Suppress("UseSwitchCompatOrMaterialCode")
                    row.addView(Switch(act).apply {
                        isChecked = visible
                        minimumHeight = px(44f)
                        ThemeManager.tintSwitch(this, pal.accent)
                        setOnCheckedChangeListener { v, on ->
                            hapticFn(v)
                            cfg.setVisible(s, on)
                            rebuildCardRows()
                            onReRender(false)
                        }
                    })
                    cardsList.addView(row)
                }
            }
            rebuildCardRows()

            col.addView(sheetButton("Reset layout & defaults", pal, primary = false) {
                cfg.resetLayout()
                cfg.accentIndex = 0
                cfg.panel = 10
                cfg.animated = true
                cfg.tiltParallax = true
                cfg.haptics = true
                onPreviewChange(null, null)
                onAnimationSettingChanged(true)
                dlg.dismiss()
                onReRender(false)
                showCustomizeSheet(null, null, onPreviewChange, onReRender, onAnimationSettingChanged)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(14f) }
            })
        }
    }

    fun showAskJarvisSheet(
        report: WeatherReport,
        alerts: List<WeatherAlert>,
        pollen: PollenReport?
    ) {
        openSheet { col, _, pal ->
            val headRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            headRow.addView(IconView(act, Glyph.SPARKLE, pal.accent), px(24f), px(24f))
            headRow.addView(sheetText("Ask Jarvis Weather", 20f, pal.sheetInkPrimary, bold = true).apply {
                setPadding(px(8f), 0, 0, 0)
            })
            col.addView(headRow)
            col.addView(sheetText("Live forecast intelligence for ${report.city}", 13f, pal.sheetInkSecondary).apply {
                setPadding(0, px(4f), 0, px(12f))
            })

            val feed = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            val inputRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, px(8f), 0, px(12f))
            }
            val input = EditText(act).apply {
                hint = "Ask about rain, workout, clothes, AQI..."
                setHintTextColor(WeatherTheme.alpha(pal.sheetInkSecondary, 0.7f))
                setTextColor(pal.sheetInkPrimary)
                textSize = 14f
                minimumHeight = px(48f)
                imeOptions = EditorInfo.IME_ACTION_SEND
                setSingleLine()
                setPadding(px(14f), px(10f), px(14f), px(10f))
                background = WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 16f)
            }
            var askJob: Job? = null

            fun submitQuestion(qText: String) {
                val q = qText.trim()
                if (q.isEmpty()) return
                input.setText("")
                askJob?.cancel()

                val qBubble = sheetText("You: $q", 13f, pal.accent, bold = true).apply {
                    setPadding(0, px(6f), 0, px(4f))
                }
                val answerCard = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(px(14f), px(12f), px(14f), px(12f))
                    background = WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 18f)
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(10f) }
                }
                val statusView = sheetText("Analyzing live sky & forecast...", 14f, pal.sheetInkSecondary)
                answerCard.addView(statusView)
                feed.addView(qBubble, 0)
                feed.addView(answerCard, 1)

                askJob = scope.launch {
                    val reply = WeatherAiAssistant.ask(act, report, alerts, pollen, cfg, q)
                    answerCard.removeAllViews()
                    answerCard.addView(
                        sheetText(
                            if (reply.poweredByAi) "JARVIS AI METEOROLOGIST" else "JARVIS LOCAL ENGINE",
                            10f,
                            pal.accent,
                            bold = true
                        ).apply { letterSpacing = 0.08f }
                    )
                    answerCard.addView(
                        sheetText(reply.text, 14f, pal.sheetInkPrimary).apply {
                            setPadding(0, px(5f), 0, 0)
                            setLineSpacing(0f, 1.24f)
                        }
                    )
                }
            }

            val sendBtn = LinearLayout(act).apply {
                gravity = Gravity.CENTER
                minimumWidth = px(48f)
                minimumHeight = px(48f)
                background = WeatherTheme.badgeDrawable(act, pal, 16f)
                addView(IconView(act, Glyph.SPARKLE, pal.onAccent), px(20f), px(20f))
                setOnClickListener {
                    hapticFn(it)
                    submitQuestion(input.text?.toString().orEmpty())
                }
                springPress()
            }
            inputRow.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = px(8f) })
            inputRow.addView(sendBtn, px(48f), px(48f))
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitQuestion(input.text?.toString().orEmpty())
                    true
                } else false
            }

            val prompts = listOf(
                "Need an umbrella?",
                "Best workout time?",
                "What should I wear?",
                "Air & pollen safe?",
                "3-day outlook?"
            )
            val promptFlow = FlowWrapLayout(act, 6f, 6f)
            prompts.forEach { prompt ->
                val chip = TextView(act).apply {
                    text = prompt
                    textSize = 12f
                    gravity = Gravity.CENTER
                    minimumHeight = px(44f)
                    setTextColor(pal.sheetInkPrimary)
                    typeface = WFonts.medium(act)
                    setPadding(px(12f), px(8f), px(12f), px(8f))
                    background = WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 16f)
                    setOnClickListener {
                        hapticFn(it)
                        submitQuestion(prompt)
                    }
                    springPress()
                }
                promptFlow.addView(chip)
            }

            col.addView(promptFlow)
            col.addView(inputRow)
            col.addView(feed)
            submitQuestion("Quick overview & best time to go outside today?")
        }
    }

    fun showKeysDialog(onSaved: () -> Unit) {
        openSheet { col, dlg, pal ->
            col.addView(sheetText("Weather API keys", 21f, pal.sheetInkPrimary, bold = true))
            col.addView(
                sheetText(
                    "Both keys are optional. Radar, 10-day forecast, air quality, US alerts and Jarvis smart alerts already work without any key.",
                    13f,
                    pal.sheetInkSecondary
                ).apply {
                    setPadding(0, px(6f), 0, px(14f))
                    setLineSpacing(0f, 1.22f)
                }
            )
            fun field(hintText: String, value: String) = EditText(act).apply {
                hint = hintText
                setText(value)
                setSingleLine()
                minimumHeight = px(48f)
                setTextColor(pal.sheetInkPrimary)
                setHintTextColor(WeatherTheme.alpha(pal.sheetInkSecondary, 0.7f))
                setPadding(px(14f), px(12f), px(14f), px(12f))
                background = WeatherTheme.pillDrawable(act, pal.sheetCardFill, pal.sheetBorder, 14f)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(10f) }
            }
            val prefs = act.getSharedPreferences("jarvis_weather", Context.MODE_PRIVATE)
            val pollenKey = field("Google Pollen API key (optional)", prefs.getString("key_pollen", "") ?: "")
            val wapiKey = field("WeatherAPI.com key (optional)", prefs.getString("key_weatherapi", "") ?: "")
            col.addView(pollenKey)
            col.addView(wapiKey)
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, px(8f), 0, 0)
            }
            row.addView(sheetButton("Cancel", pal, primary = false) { dlg.dismiss() }.apply {
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(10f) }
            })
            row.addView(sheetButton("Save keys", pal, primary = true) {
                WeatherKeys.save(act, pollenKey.text.toString(), wapiKey.text.toString())
                dlg.dismiss()
                onSaved()
            })
            col.addView(row)
        }
    }
}
