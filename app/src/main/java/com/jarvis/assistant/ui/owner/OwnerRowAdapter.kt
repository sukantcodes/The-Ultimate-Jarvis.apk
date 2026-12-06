package com.jarvis.assistant.ui.owner

import android.content.Context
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
            ViewSprings.pop(it)
            onClick(row)
        }
    }

    override fun getItemCount(): Int = rows.size

    companion object {
        fun resolveTone(context: Context, rawTone: Int): Int {
            val accent = ThemeManager.getThemeAccentColor(context)
            val secondary = ThemeManager.getThemeSecondaryColor(context)
            val success = ThemeManager.getThemeSuccessColor(context)
            val warning = ThemeManager.getThemeWarningColor(context)
            val tv = TypedValue()
            val error = if (context.theme.resolveAttribute(R.attr.themeError, tv, true)) tv.data else warning
            return when (rawTone) {
                OwnerPalette.CYAN, OwnerPalette.BLUE -> accent
                OwnerPalette.VIOLET, OwnerPalette.PINK -> secondary
                OwnerPalette.GREEN -> success
                OwnerPalette.AMBER, OwnerPalette.ORANGE -> warning
                OwnerPalette.RED -> error
                0 -> accent
                else -> rawTone
            }
        }

        fun bindRow(view: View, row: OwnerRow) {
            val ctx = view.context
            val tone = resolveTone(ctx, row.tone)
            view.background = ThemeManager.createDynamicCardDrawable(
                ctx,
                radiusDp = 16f,
                strokeWidthDp = 1f,
                accentColor = if (row.badge.isNotBlank()) ColorUtils.setAlphaComponent(tone, 140) else null
            )

            view.findViewById<TextView>(R.id.tvRowTitle).text = row.title

            val badge = view.findViewById<TextView>(R.id.tvRowBadge)
            if (row.badge.isBlank()) {
                badge.visibility = View.GONE
            } else {
                badge.visibility = View.VISIBLE
                badge.text = row.badge
                badge.setTextColor(tone)
                badge.background = ThemeManager.createDynamicBadgeDrawable(ctx, tone)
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
