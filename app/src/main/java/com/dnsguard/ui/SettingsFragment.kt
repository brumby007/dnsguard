package com.dnsguard.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.dnsguard.BuildConfig
import com.dnsguard.R
import com.dnsguard.data.Prefs
import com.dnsguard.databinding.DialogAppsBinding
import com.dnsguard.databinding.FragmentSettingsBinding
import com.dnsguard.dns.DnsVpnService
import com.dnsguard.dns.Upstream
import com.dnsguard.ui.adapter.AppAdapter
import com.google.android.material.chip.Chip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

class SettingsFragment : Fragment() {

    private var _b: FragmentSettingsBinding? = null
    private val b get() = _b!!
    private var swallow = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        _b = FragmentSettingsBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, saved: Bundle?) {
        setupUpstream()
        setupBlockMode()
        setupRetention()
        setupApps()
        setupMisc()
        setupHelp()
        b.tvAbout.text = "DNS卫士 ${BuildConfig.VERSION_NAME}\n" +
                "仅在本机处理 DNS 查询，记录与规则不会上传\n" +
                "规则语法兼容 AdGuard / ABP"
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    // ---------------- 上游 DNS ----------------

    private fun setupUpstream() {
        val doh = Prefs.upstreamMode == "doh"
        b.tgUpstreamMode.check(if (doh) R.id.btnDoh else R.id.btnUdp)
        swallow = true
        b.etUpstream.setText(if (doh) Prefs.upstreamDoh else Prefs.upstreamUdp)
        swallow = false
        renderPresets(doh)

        b.tgUpstreamMode.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val toDoh = id == R.id.btnDoh
            Prefs.upstreamMode = if (toDoh) "doh" else "udp"
            swallow = true
            b.etUpstream.setText(if (toDoh) Prefs.upstreamDoh else Prefs.upstreamUdp)
            swallow = false
            renderPresets(toDoh)
            b.tvDnsTest.text = ""
        }

        b.etUpstream.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (swallow) return
                    saveUpstream(s?.toString()?.trim().orEmpty())
                }
            }
        )

        b.btnTestDns.setOnClickListener { testDns() }
    }

    private fun saveUpstream(value: String) {
        if (Prefs.upstreamMode == "doh") Prefs.upstreamDoh = value else Prefs.upstreamUdp = value
    }

    private fun renderPresets(doh: Boolean) {
        b.chipPresets.removeAllViews()
        val presets = if (doh) listOf(
            "阿里 DoH" to "https://dns.alidns.com/dns-query",
            "腾讯 DoH" to "https://doh.pub/dns-query",
            "Cloudflare" to "https://1.1.1.1/dns-query",
            "Google" to "https://dns.google/dns-query"
        ) else listOf(
            "阿里 223.5.5.5" to "223.5.5.5",
            "腾讯 119.29.29.29" to "119.29.29.29",
            "114DNS" to "114.114.114.114",
            "Google 8.8.8.8" to "8.8.8.8"
        )
        for ((name, value) in presets) {
            val chip = Chip(requireContext()).apply {
                text = name
                isCheckable = false
                isClickable = true
                textSize = 12f
                setOnClickListener {
                    swallow = true
                    b.etUpstream.setText(value)
                    swallow = false
                    saveUpstream(value)
                    b.tvDnsTest.text = "已选择，点测试可验证连通性"
                }
            }
            b.chipPresets.addView(chip)
        }
    }

    private fun testDns() {
        b.btnTestDns.isEnabled = false
        b.tvDnsTest.text = "测试中…"
        lifecycleScope.launch {
            val ms = withContext(Dispatchers.IO) { Upstream.ping() }
            if (_b == null) return@launch
            b.btnTestDns.isEnabled = true
            b.tvDnsTest.text = if (ms >= 0) "连接正常，延迟 ${ms}ms" else "连接失败，请检查地址或网络"
        }
    }

    // ---------------- 拦截方式 ----------------

    private fun setupBlockMode() {
        b.tgBlockMode.check(if (Prefs.blockMode == "nxdomain") R.id.btnNx else R.id.btnZero)
        b.tgBlockMode.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            Prefs.blockMode = if (id == R.id.btnNx) "nxdomain" else "zero"
        }
    }

    private fun setupRetention() {
        val days = Prefs.retentionDays
        val id = when (days) {
            1 -> R.id.btn1d
            7 -> R.id.btn7d
            30 -> R.id.btn30d
            else -> R.id.btn3d
        }
        b.tgRetention.check(id)
        b.tgRetention.addOnButtonCheckedListener { _, checkedId, checked ->
            if (!checked) return@addOnButtonCheckedListener
            Prefs.retentionDays = when (checkedId) {
                R.id.btn1d -> 1
                R.id.btn7d -> 7
                R.id.btn30d -> 30
                else -> 3
            }
        }
    }

    // ---------------- 按应用分流 ----------------

    private fun setupApps() {
        b.rowApps.setOnClickListener { showAppPicker() }
        val n = Prefs.disallowedPackages.size
        b.tvAppsDesc.text = if (n == 0) getString(R.string.settings_apps_desc)
        else "已排除 $n 个应用，这些应用不经过本应用"
    }

    private fun showAppPicker() {
        val dlgBinding = DialogAppsBinding.inflate(layoutInflater)
        val selected = Prefs.disallowedPackages.toMutableSet()
        val rv = dlgBinding.rvApps
        rv.layoutManager = LinearLayoutManager(requireContext())

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.settings_apps)
            .setView(dlgBinding.root)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                Prefs.disallowedPackages = selected
                setupApps()
                if (DnsVpnService.running) {
                    Toast.makeText(requireContext(), "已保存，重新开启防护后生效", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .create()

        dialog.show()

        lifecycleScope.launch {
            val appCtx = requireContext().applicationContext
            val apps = withContext(Dispatchers.IO) { loadLaunchableApps(appCtx) }
            if (!isAdded || _b == null) return@launch
            val adapter = AppAdapter(apps, selected)
            rv.adapter = adapter
            dlgBinding.etAppSearch.addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) {
                        adapter.filter(s?.toString()?.trim().orEmpty())
                    }
                }
            )
        }
    }

    private fun loadLaunchableApps(ctx: android.content.Context): List<AppAdapter.AppEntry> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val collator = Collator.getInstance(Locale.CHINA)
        return pm.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo?.applicationInfo }
            .filter { it.packageName != ctx.packageName }
            .distinctBy { it.packageName }
            .map { AppAdapter.AppEntry(pm.getApplicationLabel(it).toString(), it.packageName) }
            .sortedWith { a, b2 -> collator.compare(a.label, b2.label) }
    }

    // ---------------- 其他 ----------------

    private fun setupMisc() {
        b.swCache.isChecked = Prefs.cacheEnabled
        b.swCache.setOnCheckedChangeListener { _, on -> Prefs.cacheEnabled = on }

        b.swBoot.isChecked = Prefs.bootStart
        b.swBoot.setOnCheckedChangeListener { _, on -> Prefs.bootStart = on }
    }

    private fun setupHelp() {
        b.rowPrivateDns.setOnClickListener {
            val ok = runCatching {
                startActivity(Intent("android.settings.PRIVATE_DNS_SETTINGS"))
            }.isSuccess
            if (!ok) {
                runCatching { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
            }
            Toast.makeText(requireContext(), "请在“私人 DNS”中选择“关闭”或“自动”", Toast.LENGTH_LONG).show()
        }

        b.rowBattery.setOnClickListener {
            val pkg = requireContext().packageName
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg"))
            val ok = runCatching { startActivity(intent) }.isSuccess
            if (!ok) {
                runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
        }
    }
}
