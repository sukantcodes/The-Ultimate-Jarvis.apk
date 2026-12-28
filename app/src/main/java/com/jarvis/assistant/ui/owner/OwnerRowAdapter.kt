package com.jarvis.assistant.ui.owner

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.R
import com.jarvis.assistant.owner.OwnerPalette
import com.jarvis.assistant.owner.OwnerRow
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.ThemeManager

class OwnerRowAdapter(private val onClick: (OwnerRow) -> Unit) :
    RecyclerView.Adapter<OwnerRowAdapter.Holder>() {

    private var rows: List<OwnerRow> = emptyList()

    fun submit(newRows: List<OwnerRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_owner_row, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val row = rows[position]
        bindRow(h.itemView, row)
        h.itemView.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            onClick(row)
        }
    }

    override fun getItemCount(): Int = rows.size

    companion object {
        fun resolveTone(context: Context, rawTone: Int): Int {
            val accent = ThemeManager.getThemeAccentColor()
            val secondary = ThemeManager.getThemeSecondaryColor()
            val success = ThemeManager.getThemeSuccessColor()
            val warning = ThemeManager.getThemeWarningColor()
            val tv = TypedValue()
            val error = if (context.theme.resolveAttribute(R.attr.themeError, tv, true)) tv.data else warning
            val tvMuted = TypedValue()
            val muted = if (context.theme.resolveAttribute(R.attr.themeTextMuted, tvMuted, true)) tvMuted.data else accent
            return when (rawTone) {
                OwnerPalette.CYAN, OwnerPalette.BLUE -> accent
                OwnerPalette.VIOLET, OwnerPalette.PINK -> secondary
                OwnerPalette.GREEN -> success
                OwnerPalette.AMBER, OwnerPalette.ORANGE -> warning
                OwnerPalette.RED -> error
                OwnerPalette.GREY -> muted
                0 -> accent
                else -> rawTone
            }
        }

        fun bindRow(view: View, row: OwnerRow) {
            val ctx = view.context
            val tone = resolveTone(ctx, row.tone)
            val tvBg = TypedValue()
            val cardBg = if (ctx.theme.resolveAttribute(R.attr.themeCardBg, tvBg, true)) {
                tvBg.data
            } else if (ThemeManager.isCurrentThemeLight()) {
                Color.argb(215, 255, 255, 255)
            } else {
                Color.argb(46, 20, 30, 52)
            }
            val density = ctx.resources.displayMetrics.density

            view.background = ThemeManager.createDynamicCardDrawable(
                strokeColor = if (row.badge.isNotBlank()) ColorUtils.setAlphaComponent(tone, 140) else ColorUtils.setAlphaComponent(tone, 64),
                fillColor = cardBg,
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f,
                context = ctx
            )

            view.findViewById<TextView>(R.id.tvRowTitle).text = row.title

            val badge = view.findViewById<TextView>(R.id.tvRowBadge)
            if (row.badge.isBlank()) {
                badge.visibility = View.GONE
            } else {
                badge.visibility = View.VISIBLE
                badge.text = row.badge
                badge.setTextColor(tone)
                badge.background = GradientDrawable().apply {
                    cornerRadius = 10f * density
                    setColor(ColorUtils.setAlphaComponent(tone, 36))
                    setStroke(density.toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(tone, 130))
                }
            }

            bindLine(view.findViewById(R.id.tvRowLine2), row.line2)
            bindLine(view.findViewById(R.id.tvRowLine3), row.line3)
        }

        private fun bindLine(tv: TextView, value: String) {
            if (value.isBlank()) {
                tv.visibility = View.GONE
            } else {
                tv.visibility = View.VISIBLE
                tv.text = value
            }
        }
    }
}
