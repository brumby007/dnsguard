package com.dnsguard.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.dnsguard.data.RuleItem
import com.dnsguard.databinding.ItemRuleBinding

class RuleAdapter(
    private val onToggle: (RuleItem, Boolean) -> Unit,
    private val onDelete: (RuleItem) -> Unit
) : RecyclerView.Adapter<RuleAdapter.VH>() {

    private val items = ArrayList<RuleItem>()

    fun submit(list: List<RuleItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val r = items[position]
        val b = holder.b
        b.tvRule.text = r.raw
        b.tvRuleMeta.text = buildString {
            append(if (r.whitelist) "白名单" else "拦截")
            if (r.important) append(" · 最高优先级")
            if (r.hits > 0) append(" · 命中 ${r.hits} 次")
            if (r.listId > 0) append(" · 订阅规则")
        }
        b.swRule.setOnCheckedChangeListener(null)
        b.swRule.isChecked = r.enabled
        b.swRule.setOnCheckedChangeListener { _, checked -> onToggle(r, checked) }
        b.btnDelete.setOnClickListener { onDelete(r) }
    }

    class VH(val b: ItemRuleBinding) : RecyclerView.ViewHolder(b.root)
}
