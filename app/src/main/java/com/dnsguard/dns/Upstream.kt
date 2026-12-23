package com.dnsguard.dns

import com.dnsguard.data.Prefs
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 上游解析器：UDP 直连 或 DoH 加密查询。
 *
 * DoH 的主机名解析必须绕开 VPN（否则会回到自己的 TUN 死循环），
 * 所以内置已知 DoH 服务的 IP，未知域名走 UDP 上游引导解析。
 */
object Upstream {

    private const val TIMEOUT_MS = 4000
    private val MEDIA_DNS = "application/dns-message".toMediaType()

    /** 由 DnsVpnService 注入，用于让 socket 绕开 VPN */
    @Volatile var protector: ((DatagramSocket) -> Boolean)? = null

    private val KNOWN = mapOf(
        "dns.alidns.com" to listOf("223.5.5.5", "223.6.6.6"),
        "doh.alidns.com" to listOf("223.5.5.5"),
        "doh.pub" to listOf("1.12.12.12", "120.53.53.53"),
        "dot.pub" to listOf("1.12.12.12"),
        "dns.google" to listOf("8.8.8.8", "8.8.4.4"),
        "1.1.1.1" to listOf("1.1.1.1"),
        "cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1"),
        "dns.cloudflare.com" to listOf("1.1.1.1"),
        "doh.360.cn" to listOf("101.226.4.6"),
        "dns.dnspod.cn" to listOf("119.29.29.29")
    )

    private val ipCache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .dns(BootstrapDns)
            .build()
    }

    fun udpServers(): List<InetSocketAddress> {
        return Prefs.upstreamUdp.split(',', ' ', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull {
                runCatching { InetSocketAddress(InetAddress.getByName(it), 53) }.getOrNull()
            }
    }

    /** 查询；返回上游的原始响应报文，失败返回 null */
    fun query(packet: ByteArray): ByteArray? {
        val mode = Prefs.upstreamMode
        if (mode == "doh") {
            doh(packet)?.let { return it }
            // DoH 失败回退 UDP，保证不断网
        }
        return udp(packet)
    }

    private fun udp(packet: ByteArray): ByteArray? {
        val servers = udpServers()
        if (servers.isEmpty()) return null
        for (addr in servers) {
            val r = udpOnce(addr, packet)
            if (r != null) return r
        }
        return null
    }

    private fun udpOnce(addr: InetSocketAddress, packet: ByteArray): ByteArray? {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            // VPN 未开启时 protector 为空，此时 socket 本来就走物理网络
            protector?.invoke(socket)
            socket.soTimeout = TIMEOUT_MS
            socket.send(DatagramPacket(packet, packet.size, addr))
            val buf = ByteArray(4096)
            val resp = DatagramPacket(buf, buf.size)
            socket.receive(resp)
            if (resp.length < 12) return null
            val out = ByteArray(resp.length)
            System.arraycopy(buf, 0, out, 0, resp.length)
            return out
        } catch (e: SocketTimeoutException) {
            return null
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun doh(packet: ByteArray): ByteArray? {
        val url = Prefs.upstreamDoh.trim()
        if (url.isEmpty()) return null
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-message")
                .post(packet.toRequestBody(MEDIA_DNS))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                if (bytes.size < 12) null else {
                    // 后端可能改写 ID，统一回填
                    bytes[0] = packet[0]
                    bytes[1] = packet[1]
                    bytes
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 引导解析，只在 UDP 通道上进行，绝不走系统 DNS */
    private fun resolveViaUdp(host: String): List<InetAddress> {
        val q = DnsCodec.buildQuery(host, DnsCodec.TYPE_A)
        val resp = udp(q) ?: return emptyList()
        return DnsCodec.extractAddresses(resp, resp.size).mapNotNull {
            runCatching { InetAddress.getByName(it) }.getOrNull()
        }
    }

    private object BootstrapDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val now = System.currentTimeMillis()
            ipCache[hostname]?.let { (ips, exp) -> if (now < exp) return ips }

            val known = KNOWN[hostname]
            val ips: List<InetAddress> = if (known != null) {
                known.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
            } else {
                resolveViaUdp(hostname)
            }
            if (ips.isEmpty()) throw UnknownHostException("cannot resolve $hostname")
            ipCache[hostname] = ips to (now + 10 * 60_000L)
            return ips
        }
    }

    /** 连通性自检：返回上游延迟毫秒，-1 表示失败 */
    fun ping(): Int {
        val q = DnsCodec.buildQuery("www.baidu.com", DnsCodec.TYPE_A)
        val t0 = System.currentTimeMillis()
        val r = query(q)
        return if (r == null) -1 else (System.currentTimeMillis() - t0).toInt()
    }
}
