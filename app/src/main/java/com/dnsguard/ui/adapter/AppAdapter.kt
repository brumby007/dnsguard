package com.dnsguard.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.dnsguard.databinding.ItemAppBinding

class AppAdapter(
    private val items: List<AppEntry>,
    private val selected: MutableSet<String>
) : RecyclerView.Adapter<AppAdapter.VH>() {

    data class AppEntry(val label: String, val pkg: String)

    private val filtered = ArrayList(items)

    fun filter(keyword: String) {
        filtered.clear()
        if (keyword.isBlank()) filtered.addAll(items)
        else filtered.addAll(items.filter {
            it.label.contains(keyword, true) || it.pkg.contains(keyword, true)
        })
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount() = filtered.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = filtered[position]
        val b = holder.b
        b.tvAppName.text = e.label
        b.tvAppPkg.text = e.pkg
        b.cbApp.isChecked = selected.contains(e.pkg)
        b.root.setOnClickListener {
            if (selected.contains(e.pkg)) selected.remove(e.pkg) else selected.add(e.pkg)
            b.cbApp.isChecked = selected.contains(e.pkg)
        }
    }

    class VH(val b: ItemAppBinding) : RecyclerView.ViewHolder(b.root)
}
