package com.dnsguard.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.dnsguard.data.Prefs
import com.dnsguard.dns.DnsVpnService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != "android.intent.action.QUICKBOOT_POWERON") return
        if (!Prefs.bootStart) return
        // 开机后系统通常已授权过 VPN，直接尝试启动；未授权会静默失败
        runCatching {
            if (VpnService.prepare(context) == null) DnsVpnService.start(context)
        }
    }
}
