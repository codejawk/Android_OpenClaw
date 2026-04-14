package com.example.aiagent.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.aiagent.R

/**
 * ChatAdapter — RecyclerView adapter for the conversation history.
 *
 * User messages appear right-aligned in purple bubbles.
 * Assistant messages appear left-aligned in white bubbles.
 * Loading messages (isLoading = true) are styled with reduced opacity.
 */
class ChatAdapter(private val messages: List<ChatMessage>) :
    RecyclerView.Adapter<ChatAdapter.MessageViewHolder>() {

    // ─── View types ───
    companion object {
        private const val TYPE_USER      = 0
        private const val TYPE_ASSISTANT = 1

        // Colors
        private const val COLOR_USER_BG         = 0xFF6200EE.toInt()  // Deep purple
        private const val COLOR_ASSISTANT_BG    = 0xFFFFFFFF.toInt()  // White
        private const val COLOR_USER_TEXT       = 0xFFFFFFFF.toInt()  // White
        private const val COLOR_ASSISTANT_TEXT  = 0xFF212121.toInt()  // Near-black
        private const val COLOR_ROLE_LABEL      = 0xFF9E9E9E.toInt()  // Medium grey
        private const val COLOR_LOADING_OVERLAY = 0x66FFFFFF.toInt()  // Semi-transparent
    }

    // ─── ViewHolder ───

    inner class MessageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val container: LinearLayout = itemView.findViewById(R.id.msgContainer)
        val tvRole: TextView        = itemView.findViewById(R.id.tvRole)
        val tvContent: TextView     = itemView.findViewById(R.id.tvContent)
    }

    // ─── Adapter overrides ───

    override fun getItemViewType(position: Int): Int =
        if (messages[position].role == "user") TYPE_USER else TYPE_ASSISTANT

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_chat_message, parent, false)
        return MessageViewHolder(view)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val message = messages[position]
        val isUser = message.role == "user"

        // ── Role label ──
        holder.tvRole.text = if (isUser) "YOU" else "AGENT"
        holder.tvRole.setTextColor(COLOR_ROLE_LABEL)

        // ── Message content ──
        holder.tvContent.text = message.content
        holder.tvContent.alpha = if (message.isLoading) 0.65f else 1.0f

        // ── Bubble background ──
        val bubble = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 32f
            if (isUser) {
                // User: purple bubble, sharp bottom-right corner
                val radii = floatArrayOf(32f, 32f, 32f, 32f, 32f, 32f, 4f, 4f)
                cornerRadii = radii
                setColor(COLOR_USER_BG)
                holder.tvContent.setTextColor(COLOR_USER_TEXT)
            } else {
                // Assistant: white bubble, sharp bottom-left corner
                val radii = floatArrayOf(32f, 32f, 32f, 32f, 32f, 32f, 32f, 32f)
                cornerRadii = radii
                setColor(COLOR_ASSISTANT_BG)
                setStroke(1, Color.parseColor("#E0E0E0"))
                holder.tvContent.setTextColor(COLOR_ASSISTANT_TEXT)
            }
        }
        holder.tvContent.background = bubble

        // ── Alignment ──
        val containerParams = holder.container.layoutParams as? LinearLayout.LayoutParams
        if (containerParams != null) {
            if (isUser) {
                holder.container.gravity = Gravity.END
                holder.tvRole.gravity = Gravity.END
                containerParams.marginStart = dpToPx(holder.itemView, 80)
                containerParams.marginEnd = 0
            } else {
                holder.container.gravity = Gravity.START
                holder.tvRole.gravity = Gravity.START
                containerParams.marginStart = 0
                containerParams.marginEnd = dpToPx(holder.itemView, 80)
            }
            holder.container.layoutParams = containerParams
        }
    }

    override fun getItemCount(): Int = messages.size

    // ─── Helpers ───

    private fun dpToPx(view: View, dp: Int): Int {
        return (dp * view.resources.displayMetrics.density).toInt()
    }
}
