package com.dnsguard.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.dnsguard.R
import com.dnsguard.core.Util
import com.dnsguard.data.SubItem
import com.dnsguard.databinding.ItemSubBinding

class SubAdapter(
    private val onToggle: (SubItem, Boolean) -> Unit,
    private val onUpdate: (SubItem) -> Unit,
    private val onDelete: (SubItem) -> Unit
) : RecyclerView.Adapter<SubAdapter.VH>() {

    private val items = ArrayList<SubItem>()

    fun submit(list: List<SubItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemSubBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val s = items[position]
        val b = holder.b
        b.tvSubName.text = s.name
        b.tvSubUrl.text = if (s.builtin) "内置规则（离线可用）" else s.url
        val when_ = if (s.lastUpdate > 0) b.root.context.getString(R.string.sub_updated, Util.dateTime(s.lastUpdate))
        else b.root.context.getString(R.string.sub_never)
        b.tvSubMeta.text = "${s.count} 条 · $when_"

        b.swSub.setOnCheckedChangeListener(null)
        b.swSub.isChecked = s.enabled
        b.swSub.setOnCheckedChangeListener { _, checked -> onToggle(s, checked) }
        b.btnSubUpdate.setOnClickListener { onUpdate(s) }
        b.btnSubDelete.setOnClickListener { onDelete(s) }
        b.btnSubDelete.visibility = if (s.builtin) android.view.View.GONE else android.view.View.VISIBLE
    }

    class VH(val b: ItemSubBinding) : RecyclerView.ViewHolder(b.root)
}
