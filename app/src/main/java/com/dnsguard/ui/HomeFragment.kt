package com.dnsguard.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.dnsguard.R
import com.dnsguard.core.Util
import com.dnsguard.data.Db
import com.dnsguard.data.LogEntry
import com.dnsguard.data.Prefs
import com.dnsguard.databinding.FragmentHomeBinding
import com.dnsguard.databinding.ItemLogBinding
import com.dnsguard.dns.DnsVpnService
import com.dnsguard.rules.RuleEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeFragment : Fragment(), MainActivity.Ticker {

    private var _b: FragmentHomeBinding? = null
    private val b get() = _b!!
    private var loading = false
    private var lastLoad = 0L

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        _b = FragmentHomeBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, saved: Bundle?) {
        b.btnToggle.setOnClickListener { (activity as? MainActivity)?.toggleVpn() }
        b.btnAllLogs.setOnClickListener { (activity as? MainActivity)?.goto(R.id.nav_log) }
        b.statusCard.setOnClickListener { (activity as? MainActivity)?.toggleVpn() }
        onTick()
    }

    override fun onResume() {
        super.onResume()
        onTick()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    override fun onTick() = refresh()

    private fun refresh() {
        if (_b == null || loading) return
        val now = System.currentTimeMillis()
        if (now - lastLoad < 2500) return
        lastLoad = now
        loading = true
        val ctx = requireContext()
        val running = DnsVpnService.running

        // 状态区即时刷新，不等查询
        b.statusTitle.text = getString(if (running) R.string.status_on else R.string.status_off)
        b.statusDesc.text = getString(if (running) R.string.status_on_desc else R.string.status_off_desc)
        b.btnToggle.text = if (running) "暂停防护" else "开启防护"
        b.iconCircle.background = ContextCompat.getDrawable(
            ctx, if (running) R.drawable.bg_circle_primary else R.drawable.bg_circle_gray
        )
        b.tvRuleCount.text = "${RuleEngine.totalRules} 条"
        b.tvUpstream.text = if (Prefs.upstreamMode == "doh") {
            "DoH"
        } else {
            Prefs.upstreamUdp.split(',').firstOrNull()?.trim() ?: "-"
        }

        lifecycleScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    val (total, blocked) = Db.counts(Util.todayStart())
                    val recent = Db.queryLogs(5, 0, 0, null)
                    Triple(total, blocked, recent)
                }
                if (_b == null) return@launch
                val (total, blocked, recent) = res
                b.tvQuery.text = Util.shortCount(total)
                b.tvBlocked.text = Util.shortCount(blocked)
                b.tvRate.text = Util.pct(blocked, total)
                renderRecent(recent)
            } catch (e: Exception) {
                // 查询失败不阻塞界面
            } finally {
                loading = false
            }
        }
    }

    private fun renderRecent(list: List<LogEntry>) {
        val c = b.recentContainer
        c.removeAllViews()
        if (list.isEmpty()) {
            val tv = android.widget.TextView(requireContext())
            tv.text = getString(R.string.no_data)
            tv.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_tertiary))
            tv.textSize = 13f
            tv.setPadding(dp(16), dp(16), dp(16), dp(16))
            c.addView(tv)
            return
        }
        val inflater = LayoutInflater.from(requireContext())
        for (e in list) {
            val row = ItemLogBinding.inflate(inflater, c, false)
            bindLogRow(row.root, e)
            c.addView(row.root)
        }
    }

    private fun bindLogRow(v: View, e: LogEntry) {
        val tvDomain = v.findViewById<android.widget.TextView>(R.id.tvDomain)
        val tvMeta = v.findViewById<android.widget.TextView>(R.id.tvMeta)
        val tvTag = v.findViewById<android.widget.TextView>(R.id.tvTag)

        tvDomain.text = e.domain
        tvMeta.text = "${Util.timeOfDay(e.ts)} · ${Util.typeName(e.qtype)}" +
                (e.rule?.let { " · $it" } ?: "")
        if (e.blocked) {
            tvTag.text = "拦截"
            tvTag.setTextColor(ContextCompat.getColor(requireContext(), R.color.blocked))
            tvTag.setBackgroundResource(R.drawable.bg_tag_blocked)
        } else {
            tvTag.text = "放行"
            tvTag.setTextColor(ContextCompat.getColor(requireContext(), R.color.allowed))
            tvTag.setBackgroundResource(R.drawable.bg_tag_allowed)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
