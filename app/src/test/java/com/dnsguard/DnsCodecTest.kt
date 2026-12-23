package com.dnsguard

import com.dnsguard.dns.DnsCodec
import com.dnsguard.dns.IpPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsCodecTest {

    @Test
    fun `query round trip`() {
        val q = DnsCodec.buildQuery("ads.example.com", DnsCodec.TYPE_A, 0x1234)
        val p = DnsCodec.parseQuery(q, q.size)
        assertEquals(0x1234, p.id)
        assertNotNull(p.question)
        assertEquals("ads.example.com", p.question!!.name)
        assertEquals(DnsCodec.TYPE_A, p.question!!.type)
    }

    @Test
    fun `blocked zero response`() {
        val q = DnsCodec.buildQuery("tracker.test.com", DnsCodec.TYPE_A, 0xABCD)
        val question = DnsCodec.parseQuery(q, q.size).question!!
        val r = DnsCodec.buildBlocked(q, question, true)

        assertEquals(0xAB, r[0].toInt() and 0xFF)
        assertEquals(0xCD, r[1].toInt() and 0xFF)
        assertTrue("QR bit should be set", r[2].toInt() and 0x80 != 0)
        assertEquals("QDCOUNT", 1, ((r[4].toInt() and 0xFF) shl 8) or (r[5].toInt() and 0xFF))
        assertEquals("ANCOUNT", 1, ((r[6].toInt() and 0xFF) shl 8) or (r[7].toInt() and 0xFF))
        // 最后 4 字节应为 0.0.0.0
        assertEquals(4, r.size - question.endOffset - 12)
        for (i in r.size - 4 until r.size) assertEquals(0, r[i].toInt())
    }

    @Test
    fun `blocked nxdomain has no answer`() {
        val q = DnsCodec.buildQuery("ads.example.com", DnsCodec.TYPE_A, 1)
        val question = DnsCodec.parseQuery(q, q.size).question!!
        val r = DnsCodec.buildBlocked(q, question, false)
        assertEquals("ANCOUNT", 0, ((r[6].toInt() and 0xFF) shl 8) or (r[7].toInt() and 0xFF))
        assertEquals("RCODE=NXDOMAIN", 3, r[3].toInt() and 0x0F)
        assertEquals(q.size, r.size)
    }

    @Test
    fun `ipv4 udp packet round trip`() {
        val payload = DnsCodec.buildQuery("a.com", 1, 7)
        val v4 = ByteArray(28 + payload.size)
        v4[0] = 0x45
        v4[9] = 17
        v4[12] = 10; v4[13] = 111.toByte(); v4[14] = 222.toByte(); v4[15] = 1
        v4[16] = 10; v4[17] = 111.toByte(); v4[18] = 222.toByte(); v4[19] = 2
        v4[20] = 0x30; v4[21] = 0x39.toByte()  // src port 12345
        v4[22] = 0; v4[23] = 53
        val ulen = 8 + payload.size
        v4[24] = (ulen shr 8).toByte(); v4[25] = ulen.toByte()
        System.arraycopy(payload, 0, v4, 28, payload.size)

        val pkt = IpPacket.parseUdp(v4, v4.size)
        assertNotNull(pkt)
        assertEquals(12345, pkt!!.srcPort)
        assertEquals(53, pkt.dstPort)
        assertEquals(payload.size, pkt.payload.size)

        val reply = IpPacket.buildUdpReply(pkt, payload)
        val back = IpPacket.parseUdp(reply, reply.size)!!
        assertEquals(53, back.srcPort)
        assertEquals(12345, back.dstPort)
        assertEquals(10, back.srcIp[0].toInt())
        assertEquals(222, back.srcIp[2].toInt() and 0xFF)
    }
}
