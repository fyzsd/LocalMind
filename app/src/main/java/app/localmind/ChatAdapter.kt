package app.localmind

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import app.localmind.databinding.ItemMessageAssistantBinding
import app.localmind.databinding.ItemMessageSystemBinding
import app.localmind.databinding.ItemMessageUserBinding

/** 消息列表：用户靠右、助手靠左、系统提示居中。 */
class ChatAdapter(private val items: MutableList<Message>) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_USER = 1
        private const val TYPE_ASSISTANT = 2
        private const val TYPE_SYSTEM = 3
        private const val CURSOR = "▍"
    }

    class UserVH(val b: ItemMessageUserBinding) : RecyclerView.ViewHolder(b.root)
    class AssistantVH(val b: ItemMessageAssistantBinding) : RecyclerView.ViewHolder(b.root)
    class SystemVH(val b: ItemMessageSystemBinding) : RecyclerView.ViewHolder(b.root)

    override fun getItemViewType(position: Int): Int = when (items[position].role) {
        Message.Role.USER -> TYPE_USER
        Message.Role.ASSISTANT -> TYPE_ASSISTANT
        Message.Role.SYSTEM -> TYPE_SYSTEM
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_USER -> UserVH(ItemMessageUserBinding.inflate(inflater, parent, false))
            TYPE_ASSISTANT -> AssistantVH(ItemMessageAssistantBinding.inflate(inflater, parent, false))
            else -> SystemVH(ItemMessageSystemBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val m = items[position]
        val shown = if (m.streaming && m.text.isEmpty()) CURSOR else m.text + if (m.streaming) CURSOR else ""
        when (holder) {
            is UserVH -> holder.b.bubble.text = m.text
            is AssistantVH -> {
                holder.b.bubble.text = shown
                holder.b.source.isVisible = m.source.isNotBlank()
                holder.b.source.text = m.source
            }
            is SystemVH -> holder.b.text.text = m.text
        }
    }

    override fun getItemCount(): Int = items.size
}
