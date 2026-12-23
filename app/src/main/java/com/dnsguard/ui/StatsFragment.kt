package com.dnsguard.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.dnsguard.R
import com.dnsguard.core.Util
import com.dnsguard.data.Db
import com.dnsguard.databinding.FragmentStatsBinding
import com.dnsguard.databinding.ItemTopBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StatsFragment : Fragment(), MainActivity.Ticker {

    private var _b: FragmentStatsBinding? = null
    private val b get() = _b!!
    private var loading = false
    private var lastLoad = 0L

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        _b = FragmentStatsBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, saved: Bundle?) {
        onTick()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    override fun onTick() = load()

    private fun load() {
        if (_b == null || loading) return
        val now = System.currentTimeMillis()
        if (now - lastLoad < 9000) return
        lastLoad = now
        loading = true
        lifecycleScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    val since = System.currentTimeMillis() - 7 * 86_400_000L
                    Data(
                        Db.daily(7),
                        Db.counts(since),
                        Db.distinctDomains(since),
                        Db.topDomains(since, 8),
                        Db.topRules(since, 6)
                    )
                }
                if (_b == null) return@launch
                b.barChart.setData(res.daily)
                b.donut.setData(res.counts.first, res.counts.second)
                b.tvBlockedTotal.text = Util.shortCount(res.counts.second)
                b.tvAllowedTotal.text = Util.shortCount(res.counts.first - res.counts.second)
                b.tvUniqueDomains.text = Util.shortCount(res.unique)

                b.topDomainContainer.removeAllViews()
                if (res.domains.isEmpty()) {
                    b.topDomainContainer.addView(emptyText())
                } else {
                    res.domains.forEachIndexed { i, d ->
                        b.topDomainContainer.addView(topRow(i + 1, d.domain, d.total))
                    }
                }

                b.topRuleContainer.removeAllViews()
                if (res.rules.isEmpty()) {
                    b.topRuleContainer.addView(emptyText())
                } else {
                    res.rules.forEachIndexed { i, r ->
                        b.topRuleContainer.addView(topRow(i + 1, r.name, r.count))
                    }
                }
            } catch (e: Exception) {
            } finally {
                loading = false
            }
        }
    }

    private class Data(
        val daily: List<com.dnsguard.data.DayStat>,
        val counts: Pair<Int, Int>,
        val unique: Int,
        val domains: List<com.dnsguard.data.DomainStat>,
        val rules: List<com.dnsguard.data.NamedStat>
    )

    private fun topRow(index: Int, name: String, count: Int): View {
        val row = ItemTopBinding.inflate(LayoutInflater.from(requireContext()), b.topDomainContainer, false)
        row.tvIndex.text = index.toString()
        row.tvName.text = name
        row.tvCount.text = Util.shortCount(count)
        return row.root
    }

    private fun emptyText(): TextView {
        val tv = TextView(requireContext())
        tv.text = getString(R.string.no_data)
        tv.setTextColor(0xFF98A2B3.toInt())
        tv.textSize = 12f
        tv.setPadding(0, 12, 0, 12)
        return tv
    }
}
