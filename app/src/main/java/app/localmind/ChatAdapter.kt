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

    /** 总开关：关闭时所有思考过程都不显示。 */
    var showCot: Boolean = false

    companion object {
        const val PAYLOAD_STREAM = 1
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

    override fun getItemId(position: Int): Long = items[position].id

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val m = items[position]
        when (holder) {
            is UserVH -> holder.b.bubble.text = m.text
            is AssistantVH -> {
                holder.b.source.isVisible = m.source.isNotBlank()
                holder.b.source.text = m.source
                bindAssistant(holder, m)
            }
            is SystemVH -> holder.b.text.text = m.text
        }
    }

    /** 流式更新只刷新文字，不重绑 source / 点击监听等无关内容。 */
    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.contains(PAYLOAD_STREAM)) {
            if (holder is AssistantVH) bindAssistant(holder, items[position])
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    private fun bindAssistant(holder: AssistantVH, m: Message) {
        holder.b.bubble.text = if (m.streaming && m.text.isEmpty()) {
            CURSOR
        } else {
            m.text + if (m.streaming) CURSOR else ""
        }
        bindReasoning(holder, m)
    }

    /** 思考过程：灰色小字放在回答上方，点标题折叠/展开。 */
    private fun bindReasoning(holder: AssistantVH, m: Message) {
        val hasReasoning = m.reasoning.isNotBlank()
        holder.b.cot.isVisible = showCot && hasReasoning
        if (!showCot || !hasReasoning) return

        holder.b.cotToggle.text = holder.b.root.context.getString(
            if (m.cotExpanded) R.string.cot_header_expanded else R.string.cot_header_collapsed
        )
        holder.b.cotText.isVisible = m.cotExpanded
        holder.b.cotText.text = m.reasoning.trim()
        holder.b.cotToggle.setOnClickListener {
            m.cotExpanded = !m.cotExpanded
            notifyItemChanged(holder.bindingAdapterPosition)
        }
    }

    override fun getItemCount(): Int = items.size
}
