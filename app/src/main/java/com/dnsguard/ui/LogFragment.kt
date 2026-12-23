package com.dnsguard.ui

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.dnsguard.R
import com.dnsguard.core.Exporter
import com.dnsguard.core.Util
import com.dnsguard.data.Db
import com.dnsguard.data.LogEntry
import com.dnsguard.databinding.DialogExportBinding
import com.dnsguard.databinding.FragmentLogBinding
import com.dnsguard.ui.adapter.LogAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LogFragment : Fragment(), MainActivity.Ticker {

    private var _b: FragmentLogBinding? = null
    private val b get() = _b!!
    private var adapter: LogAdapter? = null
    private var filter = 0
    private var keyword = ""
    private var searchJob: Job? = null
    private var loading = false
    private var lastLoad = 0L

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        _b = FragmentLogBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, saved: Bundle?) {
        adapter = LogAdapter { showDetail(it) }
        b.rvLogs.layoutManager = LinearLayoutManager(requireContext())
        b.rvLogs.adapter = adapter
        b.rvLogs.itemAnimator = null

        b.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(280)
                    keyword = s?.toString()?.trim() ?: ""
                    reload(force = true)
                }
            }
        })

        b.chipGroup.setOnCheckedStateChangeListener { _, ids ->
            filter = when (ids.firstOrNull()) {
                R.id.chipBlocked -> 1
                R.id.chipAllowed -> 2
                else -> 0
            }
            reload(force = true)
        }

        b.btnExport.setOnClickListener { showExportDialog() }

        reload(force = true)
    }

    // ---------------- 导出 ----------------

    private fun showExportDialog() {
        val d = DialogExportBinding.inflate(layoutInflater)
        var range = Exporter.Range.WEEK
        var format = Exporter.Format.DOMAINS
        d.tgRange.check(R.id.btnWeek)
        d.tgFormat.check(R.id.btnDomains)

        d.tgRange.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            range = when (id) {
                R.id.btnToday -> Exporter.Range.TODAY
                R.id.btnAll -> Exporter.Range.ALL
                else -> Exporter.Range.WEEK
            }
        }
        d.tgFormat.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            format = if (id == R.id.btnCsv) Exporter.Format.CSV else Exporter.Format.DOMAINS
            d.tvExportHint.text = if (format == Exporter.Format.CSV) {
                "每条查询一行：时间、域名、类型、结果、命中规则、耗时。数据量大，建议分享成文件。"
            } else {
                "域名清单按域名聚合，标注每个域名被拦了几次；0 次的即当前规则没命中的，最适合用来排查漏拦。"
            }
        }

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle("导出记录")
            .setView(d.root)
            .setPositiveButton("分享文件", null)
            .setNeutralButton("复制文本", null)
            .setNegativeButton(R.string.btn_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                doExport(range, format, share = true)
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                doExport(range, format, share = false)
            }
        }
        dialog.show()
    }

    private fun doExport(range: Exporter.Range, format: Exporter.Format, share: Boolean) {
        val appCtx = requireContext().applicationContext
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) {
                Exporter.cleanup(appCtx)
                Exporter.build(range, format)
            }
            if (!isAdded) return@launch
            if (r.empty) {
                Toast.makeText(requireContext(), "该范围内还没有记录", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (share) {
                runCatching { Exporter.share(requireContext(), r) }
                    .onFailure {
                        Toast.makeText(requireContext(), "分享失败：${it.message}", Toast.LENGTH_SHORT).show()
                    }
            } else {
                if (r.text.length > 400_000) {
                    Toast.makeText(
                        requireContext(),
                        "内容过大（${r.text.length / 1024}KB），请改用「分享文件」",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    val ok = Exporter.copy(requireContext(), r.text)
                    Toast.makeText(
                        requireContext(),
                        if (ok) "已复制 ${r.summary}，可直接粘贴给 AI" else "复制失败",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    override fun onTick() {
        if (System.currentTimeMillis() - lastLoad < 4500) return
        reload(force = false)
    }

    fun reload(force: Boolean) {
        if (_b == null || loading) return
        loading = true
        lastLoad = System.currentTimeMillis()
        lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    Db.queryLogs(300, 0, filter, keyword)
                }
                if (_b == null) return@launch
                val ad = adapter ?: return@launch
                val changed = force || list.firstOrNull()?.ts != ad.firstTs() || list.isEmpty()
                if (changed) {
                    ad.submit(list)
                    if (force) b.rvLogs.scrollToPosition(0)
                }
                b.emptyView.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            } catch (e: Exception) {
            } finally {
                loading = false
            }
        }
    }

    private fun showDetail(e: LogEntry) {
        val msg = buildString {
            append("域名：").append(e.domain).append("\n")
            append("时间：").append(Util.dateTime(e.ts)).append("\n")
            append("类型：").append(Util.typeName(e.qtype)).append("\n")
            append("结果：").append(if (e.blocked) "已拦截" else "已放行").append("\n")
            if (e.ms > 0) append("耗时：").append(e.ms).append(" ms\n")
            e.rule?.let { append("命中规则：").append(it) }
        }
        AlertDialog.Builder(requireContext())
            .setTitle("查询详情")
            .setMessage(msg)
            .setPositiveButton("关闭", null)
            .show()
    }
}
