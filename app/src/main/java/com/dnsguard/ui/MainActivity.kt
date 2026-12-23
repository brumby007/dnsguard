package com.dnsguard.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.dnsguard.R
import com.dnsguard.databinding.ActivityMainBinding
import com.dnsguard.data.Prefs
import com.dnsguard.dns.DnsVpnService

class MainActivity : AppCompatActivity() {

    interface Ticker { fun onTick() }

    private lateinit var binding: ActivityMainBinding
    private val pages = LinkedHashMap<Int, Fragment>()
    private var currentId = R.id.nav_home

    private val ticker = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            (pages[currentId] as? Ticker)?.onTick()
            ticker.postDelayed(this, 2000)
        }
    }

    private val vpnLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            DnsVpnService.start(this)
            verifyStarted()
        } else {
            Toast.makeText(this, "需要授权 VPN 才能过滤域名", Toast.LENGTH_LONG).show()
        }
    }

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        pages[R.id.nav_home] = HomeFragment()
        pages[R.id.nav_log] = LogFragment()
        pages[R.id.nav_stats] = StatsFragment()
        pages[R.id.nav_rules] = RulesFragment()
        pages[R.id.nav_settings] = SettingsFragment()

        binding.bottomNav.setOnItemSelectedListener { item ->
            switchTo(item.itemId)
            true
        }
        switchTo(R.id.nav_home)
        askNotificationPermission()
        maybeShowOnboarding()
    }

    private fun maybeShowOnboarding() {
        if (Prefs.onboarded) return
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("使用前 30 秒")
            .setMessage(
                "1. 点「开启防护」，系统弹出 VPN 授权时选择「确定」\n\n" +
                        "2. 若系统开启了「私人 DNS」（设置 → 网络 → 私人 DNS），请改为「关闭」，否则 DNS 被加密会绕过拦截\n\n" +
                        "3. 在「规则」页添加要拦截的域名，或导入 AdGuard 订阅链接\n\n" +
                        "本应用只接管 DNS 查询，不代理其他流量，不影响网速"
            )
            .setPositiveButton("知道了") { _, _ -> Prefs.onboarded = true }
            .setCancelable(false)
            .show()
    }

    private fun switchTo(id: Int) {
        val target = pages[id] ?: return
        if (currentId == id && target.isAdded) return
        val tx = supportFragmentManager.beginTransaction()
        for ((pid, f) in pages) {
            if (pid != id && f.isAdded && !f.isHidden) tx.hide(f)
        }
        if (!target.isAdded) tx.add(R.id.container, target, id.toString()) else tx.show(target)
        tx.commitAllowingStateLoss()
        currentId = id
        (target as? Ticker)?.onTick()
    }

    override fun onResume() {
        super.onResume()
        ticker.removeCallbacks(tickRunnable)
        ticker.post(tickRunnable)
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tickRunnable)
    }

    override fun onBackPressed() {
        if (currentId != R.id.nav_home) {
            binding.bottomNav.selectedItemId = R.id.nav_home
        } else {
            super.onBackPressed()
        }
    }

    fun toggleVpn() {
        if (DnsVpnService.running) {
            DnsVpnService.stop(this)
            ticker.postDelayed({ (pages[currentId] as? Ticker)?.onTick() }, 300)
            return
        }
        val prep = VpnService.prepare(this)
        if (prep != null) {
            vpnLauncher.launch(prep)
        } else {
            DnsVpnService.start(this)
            verifyStarted()
        }
    }

    /** VPN 启动是异步的，稍后确认是否真的起来了 */
    private fun verifyStarted() {
        ticker.postDelayed({
            if (!DnsVpnService.running) {
                val err = DnsVpnService.lastError ?: "启动失败，请检查是否已有其他 VPN 在运行"
                Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            }
            (pages[currentId] as? Ticker)?.onTick()
        }, 1200)
    }

    fun goto(id: Int) {
        binding.bottomNav.selectedItemId = id
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
