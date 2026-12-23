package com.dnsguard.data

import android.content.Context
import android.content.SharedPreferences
import com.dnsguard.core.App

/**
 * 全局配置。DNS 线程高频读取，全部走内存缓存。
 */
object Prefs {

    private val sp: SharedPreferences by lazy {
        App.ctx.getSharedPreferences("dnsguard", Context.MODE_PRIVATE)
    }

    private const val K_ENABLED = "vpn_enabled"
    private const val K_UPSTREAM_MODE = "upstream_mode"      // udp / doh
    private const val K_UPSTREAM_UDP = "upstream_udp"
    private const val K_UPSTREAM_DOH = "upstream_doh"
    private const val K_BLOCK_MODE = "block_mode"            // zero / nxdomain
    private const val K_RETENTION = "retention_days"
    private const val K_DISALLOWED = "disallowed_packages"
    private const val K_BOOT_START = "boot_start"
    private const val K_CACHE = "dns_cache"

    /** 是否开启了 VPN 过滤 */
    var enabled: Boolean
        get() = sp.getBoolean(K_ENABLED, false)
        set(v) = sp.edit().putBoolean(K_ENABLED, v).apply()

    /** 上游类型：udp 或 doh */
    var upstreamMode: String
        get() = sp.getString(K_UPSTREAM_MODE, "udp") ?: "udp"
        set(v) = sp.edit().putString(K_UPSTREAM_MODE, v).apply()

    /** UDP 上游地址，可填多个（逗号分隔） */
    var upstreamUdp: String
        get() = sp.getString(K_UPSTREAM_UDP, "223.5.5.5,119.29.29.29") ?: "223.5.5.5"
        set(v) = sp.edit().putString(K_UPSTREAM_UDP, v).apply()

    /** DoH 上游 URL */
    var upstreamDoh: String
        get() = sp.getString(K_UPSTREAM_DOH, "https://dns.alidns.com/dns-query") ?: ""
        set(v) = sp.edit().putString(K_UPSTREAM_DOH, v).apply()

    /** 拦截响应：zero=返回0.0.0.0，nxdomain=返回域名不存在 */
    var blockMode: String
        get() = sp.getString(K_BLOCK_MODE, "zero") ?: "zero"
        set(v) = sp.edit().putString(K_BLOCK_MODE, v).apply()

    /** 记录保留天数 */
    var retentionDays: Int
        get() = sp.getInt(K_RETENTION, 3)
        set(v) = sp.edit().putInt(K_RETENTION, v).apply()

    /** 不走 VPN 的应用（按应用分流，不拦截） */
    var disallowedPackages: Set<String>
        get() = sp.getStringSet(K_DISALLOWED, emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet(K_DISALLOWED, v).apply()

    /** 开机自启 */
    var bootStart: Boolean
        get() = sp.getBoolean(K_BOOT_START, false)
        set(v) = sp.edit().putBoolean(K_BOOT_START, v).apply()

    /** DNS 缓存开关 */
    var cacheEnabled: Boolean
        get() = sp.getBoolean(K_CACHE, true)
        set(v) = sp.edit().putBoolean(K_CACHE, v).apply()

    /** 是否已看过首次引导 */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()
}
