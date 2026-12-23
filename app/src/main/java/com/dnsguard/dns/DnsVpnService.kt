package com.dnsguard.dns

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.dnsguard.R
import com.dnsguard.core.Notify
import com.dnsguard.data.Db
import com.dnsguard.data.LogEntry
import com.dnsguard.data.Prefs
import com.dnsguard.rules.RuleEngine
import com.dnsguard.ui.MainActivity
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 只接管 DNS 的本地 VPN。
 *
 * 关键设计：路由只添加虚拟 DNS 地址 10.111.222.2/32，
 * 其余流量完全不进入 TUN，因此不影响网速、不额外耗电，
 * 也不与需要全局代理的场景打架。
 *
 * 做法：把 VPN 的 dnsServer 指向虚拟地址，系统所有 DNS 查询都会发到这里，
 * 我们解析后决定放行（转发上游）还是拦截（直接回包）。
 */
class DnsVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.dnsguard.START"
        const val ACTION_STOP = "com.dnsguard.STOP"
        private const val CHANNEL_ID = "dnsguard_status"
        private const val NOTIF_ID = 1001
        const val VIRTUAL_ADDR = "10.111.222.1"
        const val VIRTUAL_DNS = "10.111.222.2"
        private const val VIRTUAL_NET = "10.111.222.0"
        private const val VIRTUAL_PREFIX = 24

        @Volatile var running = false
            private set
        @Volatile var lastError: String? = null

        fun start(ctx: Context) {
            val i = Intent(ctx, DnsVpnService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            val i = Intent(ctx, DnsVpnService::class.java).setAction(ACTION_STOP)
            ctx.startService(i)
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    @Volatile private var stopping = false
    private var pool = Executors.newFixedThreadPool(4)
    private val writeLock = Any()
    private var out: FileOutputStream? = null

    private val logQueue = ConcurrentLinkedQueue<LogEntry>()
    private var scheduler: ScheduledExecutorService? = null
    private val blockedToday = AtomicInteger(0)

    private class CacheEntry(val resp: ByteArray, val exp: Long)
    private val cache = object : LinkedHashMap<String, CacheEntry>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean = size > 800
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        if (running) return START_STICKY

        if (!ensureRules()) {
            lastError = "规则引擎加载失败"
            stopSelf()
            return START_NOT_STICKY
        }

        val ok = try {
            establish()
        } catch (e: Exception) {
            lastError = "建立 VPN 失败：${e.message}"
            false
        }
        if (!ok) {
            stopSelf()
            return START_NOT_STICKY
        }

        running = true
        Prefs.enabled = true
        stopping = false
        blockedToday.set(0)
        if (pool.isShutdown) pool = Executors.newFixedThreadPool(4)
        worker = Thread({ loop() }, "dns-loop").apply { start() }
        scheduler = Executors.newSingleThreadScheduledExecutor().apply {
            scheduleWithFixedDelay({ flushLogs() }, 2, 2, TimeUnit.SECONDS)
            scheduleWithFixedDelay({ updateNotification() }, 15, 15, TimeUnit.SECONDS)
        }
        updateNotification()
        return START_STICKY
    }

    private fun ensureRules(): Boolean {
        if (!RuleEngine.loaded) {
            return runCatching { RuleEngine.reload(); true }.getOrDefault(false)
        }
        return true
    }

    private fun establish(): Boolean {
        val b = Builder()
            .setSession(getString(R.string.app_name))
            .addAddress(VIRTUAL_ADDR, VIRTUAL_PREFIX)
            .addDnsServer(VIRTUAL_DNS)
            .addRoute(VIRTUAL_NET, VIRTUAL_PREFIX)
            .allowFamily(android.system.OsConstants.AF_INET)
            .setBlocking(true)
            .setMtu(1500)

        if (Build.VERSION.SDK_INT >= 29) {
            b.setMetered(false)
        }
        // 点击通知回到应用
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        b.setConfigureIntent(pi)

        // 按应用分流：被排除的应用完全不经过本 VPN
        for (p in Prefs.disallowedPackages) {
            runCatching { b.addDisallowedApplication(p) }
        }
        runCatching { b.addDisallowedApplication(packageName) }

        tun = b.establish()
        if (tun == null) {
            lastError = "其他 VPN 正在运行，或系统拒绝了 VPN 请求"
            return false
        }
        out = FileOutputStream(tun!!.fileDescriptor)
        Upstream.protector = { s -> runCatching { protect(s) }.getOrDefault(false) }
        return true
    }

    // ---------------- 主循环 ----------------

    private fun loop() {
        val fd = tun?.fileDescriptor ?: return
        val input = FileInputStream(fd)
        val buf = ByteArray(32767)
        while (!stopping) {
            val n = try {
                input.read(buf)
            } catch (e: IOException) {
                break
            }
            if (n <= 0) continue
            val pkt = IpPacket.parseUdp(buf, n) ?: continue
            if (pkt.dstPort != 53) continue
            try {
                pool.execute { handleQuery(pkt) }
            } catch (e: Exception) {
                // 线程池已关闭
            }
        }
        runCatching { input.close() }
    }

    private fun handleQuery(pkt: IpPacket.Udp) {
        val t0 = System.currentTimeMillis()
        val parsed = DnsCodec.parseQuery(pkt.payload, pkt.payload.size)
        val q = parsed.question
        if (q == null || q.name.isEmpty()) return

        // 反向解析（in-addr.arpa / ip6.arpa）是系统在做本地网络探测，
        // 直接转发但不记录、不拦截，否则日志全是噪音
        if (q.name.endsWith(".in-addr.arpa") || q.name.endsWith(".ip6.arpa") || q.name == "arpa") {
            val resp = Upstream.query(pkt.payload)
            if (resp != null) {
                synchronized(writeLock) { runCatching { out?.write(IpPacket.buildUdpReply(pkt, resp)) } }
            }
            return
        }

        val m = RuleEngine.match(q.name, q.type, null, -1)
        val reply: ByteArray
        if (m != null && m.blocked) {
            reply = DnsCodec.buildBlocked(pkt.payload, q, Prefs.blockMode != "nxdomain")
            blockedToday.incrementAndGet()
            pushLog(LogEntry(t0, q.name, q.type, true, m.rule, ms = 0))
        } else {
            val resp = fromCache(q.name, q.type, pkt.payload) ?: run {
                val r = Upstream.query(pkt.payload)
                if (r != null) putCache(q.name, q.type, r)
                r
            }
            reply = resp ?: DnsCodec.buildServFail(pkt.payload, q)
            pushLog(
                LogEntry(
                    t0, q.name, q.type, false, null,
                    ms = (System.currentTimeMillis() - t0).toInt()
                )
            )
        }

        val outPkt = IpPacket.buildUdpReply(pkt, reply)
        synchronized(writeLock) {
            runCatching { out?.write(outPkt) }
        }
    }

    private fun fromCache(domain: String, type: Int, query: ByteArray): ByteArray? {
        if (!Prefs.cacheEnabled) return null
        val key = "$domain|$type"
        synchronized(cache) {
            val e = cache[key] ?: return null
            if (System.currentTimeMillis() > e.exp) {
                cache.remove(key)
                return null
            }
            val r = e.resp.copyOf()
            if (r.size >= 2) {
                r[0] = query[0]; r[1] = query[1]
            }
            return r
        }
    }

    private fun putCache(domain: String, type: Int, resp: ByteArray) {
        if (!Prefs.cacheEnabled || resp.size < 12) return
        // 只缓存成功响应
        val rcode = resp[3].toInt() and 0x0F
        if (rcode != 0) return
        var ttl = DnsCodec.minTtl(resp, resp.size)
        if (ttl <= 0) return
        ttl = ttl.coerceIn(30, 3600)
        synchronized(cache) {
            cache["$domain|$type"] = CacheEntry(resp.copyOf(), System.currentTimeMillis() + ttl * 1000L)
        }
    }

    private fun pushLog(e: LogEntry) {
        // DNS 线程绝不碰数据库，队列过载时丢弃最旧的，保证解析不被拖慢
        if (logQueue.size > 2000) logQueue.poll()
        logQueue.add(e)
    }

    private fun flushLogs() {
        if (logQueue.isEmpty()) return
        val batch = ArrayList<LogEntry>(64)
        while (batch.size < 200) {
            val e = logQueue.poll() ?: break
            batch.add(e)
        }
        if (batch.isNotEmpty()) runCatching { Db.insertLogs(batch) }
        runCatching { RuleEngine.flushHits() }
    }

    // ---------------- 通知 ----------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_ID, "运行状态", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            ch.description = "DNS 过滤服务的常驻通知"
            Notify.manager(this).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("DNS 过滤已开启")
            .setContentText("已拦截 ${blockedToday.get()} 次请求 · 点按查看详情")
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()
    }

    private fun startForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, buildNotification(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, buildNotification())
            }
        } catch (e: Exception) {
            lastError = "前台服务启动失败：${e.message}"
        }
    }

    private fun updateNotification() {
        runCatching { Notify.manager(this).notify(NOTIF_ID, buildNotification()) }
    }

    // ---------------- 停止 ----------------

    private fun shutdown() {
        stopping = true
        running = false
        Prefs.enabled = false
        flushLogs()
        runCatching { worker?.interrupt() }
        worker = null
        pool.shutdownNow()
        scheduler?.shutdownNow()
        scheduler = null
        runCatching { out?.close() }
        out = null
        runCatching { tun?.close() }
        tun = null
        Upstream.protector = null
        runCatching { stopForeground(true) }
        stopSelf()
    }

    override fun onRevoke() {
        shutdown()
        super.onRevoke()
    }

    override fun onDestroy() {
        if (running) shutdown()
        super.onDestroy()
    }
}
