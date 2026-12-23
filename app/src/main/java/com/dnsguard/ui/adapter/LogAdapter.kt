package com.dnsguard.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.dnsguard.R
import com.dnsguard.core.Util
import com.dnsguard.data.LogEntry
import com.dnsguard.databinding.ItemLogBinding

class LogAdapter(
    private val onClick: (LogEntry) -> Unit
) : RecyclerView.Adapter<LogAdapter.VH>() {

    private val items = ArrayList<LogEntry>(128)

    fun submit(list: List<LogEntry>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun firstTs(): Long = items.firstOrNull()?.ts ?: 0L

    fun isEmpty() = items.isEmpty()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemLogBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = items[position]
        val b = holder.b
        b.tvDomain.text = e.domain
        b.tvMeta.text = buildString {
            append(Util.timeOfDay(e.ts))
            append(" · ")
            append(Util.typeName(e.qtype))
            if (e.ms > 0) append(" · ${e.ms}ms")
            e.rule?.let { append(" · $it") }
        }
        val ctx = b.root.context
        if (e.blocked) {
            b.tvTag.text = "拦截"
            b.tvTag.setTextColor(ContextCompat.getColor(ctx, R.color.blocked))
            b.tvTag.setBackgroundResource(R.drawable.bg_tag_blocked)
        } else {
            b.tvTag.text = "放行"
            b.tvTag.setTextColor(ContextCompat.getColor(ctx, R.color.allowed))
            b.tvTag.setBackgroundResource(R.drawable.bg_tag_allowed)
        }
        b.root.setOnClickListener { onClick(e) }
    }

    class VH(val b: ItemLogBinding) : RecyclerView.ViewHolder(b.root) {
        init {
            b.root.isClickable = true
        }
    }
}
