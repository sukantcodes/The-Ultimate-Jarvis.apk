package com.jarvis.assistant.ui.chat

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.databinding.ItemChatTurnBinding

class ChatAdapter : ListAdapter<ChatTurn, ChatAdapter.ChatViewHolder>(DiffCallback) {

    /** Turns that have already sprung in once; pre-existing history stays still (#60). */
    private val animated = HashSet<String>()
    private var initialSeeded = false

    fun seedSeen(ids: Collection<String>) {
        synchronized(animated) {
            animated.addAll(ids)
            initialSeeded = true
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val binding = ItemChatTurnBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ChatViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        val turn = getItem(position)
        val firstShow = synchronized(animated) { if (initialSeeded) animated.add(turn.id) else { animated.add(turn.id); false } }
        holder.bind(turn, animate = firstShow)
    }

    class ChatViewHolder(private val binding: ItemChatTurnBinding) : RecyclerView.ViewHolder(binding.root) {
        init {
            // The turn surfaces are flat by design; keep them out of the app-wide glass-card scanner.
            binding.boxUserMessage.setTag(com.jarvis.assistant.ui.glass.LiquidTouch.SKIP_TAG_KEY, true)
            binding.boxJarvisMessage.setTag(com.jarvis.assistant.ui.glass.LiquidTouch.SKIP_TAG_KEY, true)
        }

        fun bind(turn: ChatTurn, animate: Boolean) {
            val ctx = binding.root.context
            binding.tvTimestamp.text = chatStamp(turn.timestamp)
            binding.tvUserTranscript.text = turn.userTranscript
            binding.tvUserTranscript.setTextIsSelectable(true)
            // A turn with no spoken/typed request (e.g. a proactive reply) shows only the reply bubble.
            binding.boxUserMessage.visibility =
                if (turn.userTranscript.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
            binding.boxJarvisMessage.visibility =
                if (turn.jarvisResponse.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
            binding.tvJarvisResponse.setTextIsSelectable(true)
            MarkdownRenderer.attachLinkTouch(binding.tvJarvisResponse)
            binding.tvJarvisResponse.text = MarkdownRenderer.render(
                turn.jarvisResponse,
                binding.root.resources.displayMetrics.density,
                AnswerPalette.forKey(turn.id, ctx)
            )
            // A newly arrived turn springs in once; a turn already seen (or scrolled back) stays still.
            if (animate) {
                val side = if (binding.tvUserTranscript.text.isNullOrBlank()) -1 else 1
                com.jarvis.assistant.ui.chat.motion.ChatboxMotion.arrive(binding.root, side = side)
            } else {
                com.jarvis.assistant.ui.chat.motion.ChatboxMotion.reset(binding.root)
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<ChatTurn>() {
        /** The centred date/time stamp over a turn, e.g. "Aaj, 12:18 pm" or "24 Dec, 12:18 pm" (#93). */
        internal fun chatStamp(timestampMillis: Long): String {
            val locale = java.util.Locale.getDefault()
            val time = java.text.SimpleDateFormat("h:mm a", locale)
                .format(java.util.Date(timestampMillis)).lowercase(locale)
            val cal = java.util.Calendar.getInstance()
            val todayDay = cal.get(java.util.Calendar.DAY_OF_YEAR)
            val todayYear = cal.get(java.util.Calendar.YEAR)
            cal.timeInMillis = timestampMillis
            val turnDay = cal.get(java.util.Calendar.DAY_OF_YEAR)
            val turnYear = cal.get(java.util.Calendar.YEAR)
            return when {
                turnYear == todayYear && turnDay == todayDay -> "Aaj · $time"
                turnYear == todayYear && turnDay == todayDay - 1 -> "Kal · $time"
                else -> "${java.text.SimpleDateFormat("dd MMM", locale).format(java.util.Date(timestampMillis))} · $time"
            }
        }

        override fun areItemsTheSame(oldItem: ChatTurn, newItem: ChatTurn): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: ChatTurn, newItem: ChatTurn): Boolean =
            oldItem == newItem
    }
}
