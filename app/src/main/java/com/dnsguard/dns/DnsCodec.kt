package com.dnsguard.dns

/**
 * 极简 DNS 报文编解码：只解析问题区、构造拦截响应。
 *
 * 报文格式（RFC 1035）：
 *   header 12B | QNAME(varlen) QTYPE(2) QCLASS(2) | answer...
 * 拦截时直接回一个 A=0.0.0.0 或 NXDOMAIN 的响应，比丢弃更果断，
 * 不会让应用卡在等待超时上。
 */
object DnsCodec {

    const val TYPE_A = 1
    const val TYPE_AAAA = 28

    data class Question(val name: String, val type: Int, val klass: Int, val endOffset: Int)
    data class Parsed(val id: Int, val question: Question?)

    /** 解析查询报文，失败返回 question=null */
    fun parseQuery(buf: ByteArray, len: Int): Parsed {
        if (len < 12) return Parsed(0, null)
        val id = u16(buf, 0)
        val qdCount = u16(buf, 4)
        if (qdCount < 1) return Parsed(id, null)

        var p = 12
        val sb = StringBuilder(64)
        while (p < len) {
            val l = buf[p].toInt() and 0xFF
            if (l == 0) { p++; break }
            if (l and 0xC0 != 0) return Parsed(id, null) // 问题区不应出现压缩指针
            if (p + 1 + l > len) return Parsed(id, null)
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 0 until l) {
                val c = buf[p + 1 + i].toInt() and 0xFF
                sb.append(if (c in 33..126) c.toChar() else '_')
            }
            p += 1 + l
            if (sb.length > 255) return Parsed(id, null)
        }
        if (p + 4 > len) return Parsed(id, null)
        val type = u16(buf, p)
        val klass = u16(buf, p + 2)
        p += 4
        return Parsed(id, Question(sb.toString().lowercase(), type, klass, p))
    }

    /** 校验一个报文是否是合法 DNS 响应（有问有答，QR=1） */
    fun looksLikeResponse(buf: ByteArray, len: Int): Boolean {
        if (len < 12) return false
        return (buf[2].toInt() and 0x80) != 0
    }

    /**
     * 构造拦截响应。
     * @param zero  true=返回 0.0.0.0（A）/ ::（AAAA）；false=NXDOMAIN
     */
    fun buildBlocked(query: ByteArray, q: Question, zero: Boolean): ByteArray {
        val qlen = q.endOffset - 12
        val answerLen = if (zero && q.type == TYPE_A) 16 else if (zero && q.type == TYPE_AAAA) 28 else 0
        val out = ByteArray(q.endOffset + answerLen)
        System.arraycopy(query, 0, out, 0, q.endOffset)

        // flags: QR=1 RA=1 RD 保留原值
        val rd = (query[2].toInt() and 0x01)
        var f1 = 0x80 or rd          // QR + RD
        var f2 = 0x80                // RA
        if (!zero) f2 = f2 or 0x03   // RCODE=3 NXDOMAIN
        out[2] = f1.toByte()
        out[3] = f2.toByte()
        // QDCOUNT=1 ANCOUNT=answerLen>0?1:0 NSCOUNT=0 ARCOUNT=0
        putU16(out, 4, 1)
        putU16(out, 6, if (answerLen > 0) 1 else 0)
        putU16(out, 8, 0)
        putU16(out, 10, 0)

        if (answerLen > 0) {
            var p = q.endOffset
            out[p++] = 0xC0.toByte(); out[p++] = 0x0C  // 指向问题区域名
            putU16(out, p, q.type); p += 2
            putU16(out, p, 1); p += 2                  // CLASS IN
            putU32(out, p, 60); p += 4                 // TTL 60s
            if (q.type == TYPE_A) {
                putU16(out, p, 4); p += 2
                // 0.0.0.0
                p += 4
            } else {
                putU16(out, p, 16); p += 2
                p += 16
            }
        }
        return out
    }

    fun buildServFail(query: ByteArray, q: Question): ByteArray {
        val out = ByteArray(q.endOffset)
        System.arraycopy(query, 0, out, 0, q.endOffset)
        out[2] = (0x80 or (query[2].toInt() and 0x01)).toByte()
        out[3] = (0x82).toByte() // RA + SERVFAIL
        putU16(out, 4, 1); putU16(out, 6, 0); putU16(out, 8, 0); putU16(out, 10, 0)
        return out
    }

    /** 从响应中提取最小的 TTL（秒），用于缓存过期时间 */
    fun minTtl(buf: ByteArray, len: Int): Int {
        val p = parseQuery(buf, len)
        val q = p.question ?: return 0
        var pos = q.endOffset
        val an = u16(buf, 6)
        var min = Int.MAX_VALUE
        var i = 0
        while (i < an && pos + 10 <= len) {
            // 跳过 name（可能带压缩指针）
            if (pos >= len) break
            if ((buf[pos].toInt() and 0xC0) == 0xC0) {
                pos += 2
            } else {
                while (pos < len && buf[pos].toInt() != 0) pos += (buf[pos].toInt() and 0xFF) + 1
                pos += 1
            }
            if (pos + 10 > len) break
            val ttl = ((buf[pos + 4].toInt() and 0xFF) shl 24) or ((buf[pos + 5].toInt() and 0xFF) shl 16) or
                    ((buf[pos + 6].toInt() and 0xFF) shl 8) or (buf[pos + 7].toInt() and 0xFF)
            val rdlen = u16(buf, pos + 8)
            if (ttl in 1 until min) min = ttl
            pos += 10 + rdlen
            i++
        }
        return if (min == Int.MAX_VALUE) 0 else min
    }

    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    private fun putU16(b: ByteArray, o: Int, v: Int) {
        b[o] = (v shr 8).toByte(); b[o + 1] = v.toByte()
    }
    private fun putU32(b: ByteArray, o: Int, v: Int) {
        b[o] = (v shr 24).toByte(); b[o + 1] = (v shr 16).toByte()
        b[o + 2] = (v shr 8).toByte(); b[o + 3] = v.toByte()
    }

    /** 构造一个标准查询包（供内部引导解析使用） */
    fun buildQuery(name: String, type: Int, id: Int = (0..0xFFFF).random()): ByteArray {
        val labels = name.trim('.').split('.')
        var len = 12
        for (l in labels) len += 1 + l.length
        len += 5
        val b = ByteArray(len)
        putU16(b, 0, id)
        putU16(b, 2, 0x0100) // RD
        putU16(b, 4, 1)
        var p = 12
        for (l in labels) {
            b[p++] = l.length.toByte()
            val bytes = l.toByteArray(Charsets.US_ASCII)
            System.arraycopy(bytes, 0, b, p, bytes.size)
            p += bytes.size
        }
        b[p++] = 0
        putU16(b, p, type); p += 2
        putU16(b, p, 1)
        return b
    }

    /** 提取响应中的 A / AAAA 记录（用于自定义 DoH 主机名引导解析） */
    fun extractAddresses(buf: ByteArray, len: Int): List<String> {
        val q = parseQuery(buf, len).question ?: return emptyList()
        var pos = q.endOffset
        val an = u16(buf, 6)
        val out = ArrayList<String>(4)
        var i = 0
        while (i < an && pos < len) {
            if ((buf[pos].toInt() and 0xC0) == 0xC0) pos += 2
            else {
                while (pos < len && buf[pos].toInt() != 0) pos += (buf[pos].toInt() and 0xFF) + 1
                pos += 1
            }
            if (pos + 10 > len) break
            val type = u16(buf, pos)
            val rdlen = u16(buf, pos + 8)
            val rd = pos + 10
            if (rd + rdlen > len) break
            if (type == TYPE_A && rdlen == 4) {
                out.add("${buf[rd].toInt() and 0xFF}.${buf[rd + 1].toInt() and 0xFF}.${buf[rd + 2].toInt() and 0xFF}.${buf[rd + 3].toInt() and 0xFF}")
            } else if (type == TYPE_AAAA && rdlen == 16) {
                runCatching {
                    out.add(java.net.InetAddress.getByAddress(buf.copyOfRange(rd, rd + 16)).hostAddress ?: "")
                }
            }
            pos = rd + rdlen
            i++
        }
        return out
    }

    fun typeName(t: Int): String = when (t) {
        1 -> "A"; 28 -> "AAAA"; 5 -> "CNAME"; 15 -> "MX"; 16 -> "TXT"; 65 -> "HTTPS"
        12 -> "PTR"; 6 -> "SOA"; 2 -> "NS"; 33 -> "SRV"; else -> "T$t"
    }
}
