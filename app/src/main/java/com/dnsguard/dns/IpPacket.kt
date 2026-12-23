package com.dnsguard.dns

/**
 * IP 包解析与响应构造（只处理 UDP）。
 * TUN 里读到的是应用侧发出的原始 IP 包，回包必须交换源/目的并重算校验和。
 */
object IpPacket {

    class Udp(
        val version: Int,
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val payload: ByteArray
    )

    fun parseUdp(buf: ByteArray, len: Int): Udp? {
        if (len < 20) return null
        val v = (buf[0].toInt() shr 4) and 0xF
        return if (v == 4) parseV4(buf, len) else if (v == 6) parseV6(buf, len) else null
    }

    private fun parseV4(b: ByteArray, len: Int): Udp? {
        val ihl = (b[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 8) return null
        if ((b[9].toInt() and 0xFF) != 17) return null          // 非 UDP
        val frag = ((b[6].toInt() and 0xFF) shl 8) or (b[7].toInt() and 0xFF)
        if (frag and 0x1FFF != 0) return null                    // 分片不管
        val src = b.copyOfRange(12, 16)
        val dst = b.copyOfRange(16, 20)
        return readUdp(b, ihl, len, 4, src, dst)
    }

    private fun parseV6(b: ByteArray, len: Int): Udp? {
        if (len < 48) return null
        // 仅处理 next header=UDP，扩展头链跳过太复杂，直接忽略
        if ((b[6].toInt() and 0xFF) != 17) return null
        val src = b.copyOfRange(8, 24)
        val dst = b.copyOfRange(24, 40)
        return readUdp(b, 40, len, 6, src, dst)
    }

    private fun readUdp(b: ByteArray, off: Int, len: Int, ver: Int, src: ByteArray, dst: ByteArray): Udp? {
        if (off + 8 > len) return null
        val sp = ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
        val dp = ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
        val udpLen = ((b[off + 4].toInt() and 0xFF) shl 8) or (b[off + 5].toInt() and 0xFF)
        val avail = len - off - 8
        val payLen = if (udpLen >= 8) minOf(udpLen - 8, avail) else avail
        if (payLen <= 0) return null
        return Udp(ver, src, dst, sp, dp, b.copyOfRange(off + 8, off + 8 + payLen))
    }

    /** 构造回包：源=原目的，目的=原源 */
    fun buildUdpReply(pkt: Udp, payload: ByteArray): ByteArray {
        return if (pkt.version == 4) buildV4(pkt, payload) else buildV6(pkt, payload)
    }

    private fun buildV4(pkt: Udp, payload: ByteArray): ByteArray {
        val total = 20 + 8 + payload.size
        val b = ByteArray(total)
        b[0] = 0x45
        b[1] = 0
        b[2] = (total shr 8).toByte(); b[3] = total.toByte()
        b[4] = 0; b[5] = 0
        b[6] = 0x40                                // DF
        b[7] = 0
        b[8] = 64                                  // TTL
        b[9] = 17
        System.arraycopy(pkt.dstIp, 0, b, 12, 4)   // src = 原 dst
        System.arraycopy(pkt.srcIp, 0, b, 16, 4)
        val ck = checksum(b, 0, 20)
        b[10] = (ck shr 8).toByte(); b[11] = ck.toByte()

        val o = 20
        putPort(b, o, pkt.dstPort)
        putPort(b, o + 2, pkt.srcPort)
        val ulen = 8 + payload.size
        b[o + 4] = (ulen shr 8).toByte(); b[o + 5] = ulen.toByte()
        b[o + 6] = 0; b[o + 7] = 0                 // IPv4 UDP 校验和可选，置 0
        System.arraycopy(payload, 0, b, o + 8, payload.size)
        return b
    }

    private fun buildV6(pkt: Udp, payload: ByteArray): ByteArray {
        val ulen = 8 + payload.size
        val total = 40 + ulen
        val b = ByteArray(total)
        b[0] = 0x60
        b[4] = (ulen shr 8).toByte(); b[5] = ulen.toByte()
        b[6] = 17
        b[7] = 64
        System.arraycopy(pkt.dstIp, 0, b, 8, 16)
        System.arraycopy(pkt.srcIp, 0, b, 24, 16)

        val o = 40
        putPort(b, o, pkt.dstPort)
        putPort(b, o + 2, pkt.srcPort)
        b[o + 4] = (ulen shr 8).toByte(); b[o + 5] = ulen.toByte()
        System.arraycopy(payload, 0, b, o + 8, payload.size)

        // 伪头校验和
        val pseudo = ByteArray(40 + ulen)
        System.arraycopy(b, 8, pseudo, 0, 32)      // src + dst
        pseudo[32] = (ulen shr 24).toByte(); pseudo[33] = (ulen shr 16).toByte()
        pseudo[34] = (ulen shr 8).toByte(); pseudo[35] = ulen.toByte()
        pseudo[39] = 17
        System.arraycopy(b, o, pseudo, 40, ulen)
        val ck = checksum(pseudo, 0, pseudo.size)
        b[o + 6] = (ck shr 8).toByte(); b[o + 7] = ck.toByte()
        return b
    }

    private fun putPort(b: ByteArray, o: Int, p: Int) {
        b[o] = (p shr 8).toByte(); b[o + 1] = p.toByte()
    }

    private fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        val end = off + len
        while (i + 1 < end) {
            sum += ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) sum += (b[i].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }
}
