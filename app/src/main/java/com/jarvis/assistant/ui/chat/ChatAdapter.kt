package com.jarvis.assistant.ui.chat

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.databinding.ItemChatTurnBinding

class ChatAdapter : ListAdapter<ChatTurn, ChatAdapter.ChatViewHolder>(DiffCallback) {

    // Turns that have already sprung in once; recycled holders binding a seen turn stay still.
    private val animated = HashSet<String>()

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
        val firstShow = synchronized(animated) { animated.add(turn.id) }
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
            // A turn with no spoken/typed request (e.g. a proactive reply) shows only the reply bubble.
            binding.boxUserMessage.visibility =
                if (turn.userTranscript.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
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
        /** The centred time stamp over a turn, e.g. "12:18 pm". */
        internal fun chatStamp(timestampMillis: Long): String =
            java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
                .format(java.util.Date(timestampMillis))
                .lowercase(java.util.Locale.getDefault())

        override fun areItemsTheSame(oldItem: ChatTurn, newItem: ChatTurn): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: ChatTurn, newItem: ChatTurn): Boolean =
            oldItem == newItem
    }
}
