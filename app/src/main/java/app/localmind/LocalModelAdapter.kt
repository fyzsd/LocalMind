package app.localmind

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import app.localmind.databinding.ItemLocalModelBinding

/** 模型目录列表：名称 + 大小 / GGUF / 量化标签，点击加载。 */
class LocalModelAdapter(
    private var items: List<LocalModel> = emptyList(),
    private val onClick: (LocalModel) -> Unit,
) : RecyclerView.Adapter<LocalModelAdapter.VH>() {

    class VH(val b: ItemLocalModelBinding) : RecyclerView.ViewHolder(b.root)

    fun submit(list: List<LocalModel>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemLocalModelBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val m = items[position]
        holder.b.name.text = m.displayName
        holder.b.sizeChip.text = m.sizeText
        val quant = m.quant
        holder.b.quantChip.isVisible = quant != null
        holder.b.quantChip.text = quant ?: ""
        holder.b.root.setOnClickListener { onClick(m) }
    }
}
