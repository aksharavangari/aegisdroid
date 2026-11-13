package org.aegisdroid.app.adblock

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DnsPacketUtilsTest {

    private fun makeDnsQuery(txId: Int, domain: String, qtype: Int = 1): ByteArray {
        val labels = domain.trim('.').split('.')
        val qname = labels.flatMap { label ->
            val b = label.toByteArray(Charsets.US_ASCII)
            listOf(b.size.toByte()) + b.toList()
        }.toByteArray() + byteArrayOf(0)
        val header = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
            .putShort(txId.toShort())
            .putShort(0x0100.toShort()) // RD
            .putShort(1).putShort(0).putShort(0).putShort(0)
            .array()
        val question = ByteBuffer.allocate(qname.size + 4).order(ByteOrder.BIG_ENDIAN)
            .put(qname).putShort(qtype.toShort()).putShort(1).array()
        return header + question
    }

    @Test
    fun `buildDnsNxDomainResponse preserves txid flags and question`() {
        val q = makeDnsQuery(0x1A2B, "ads.example.com")
        val r = DnsPacketUtils.buildDnsNxDomainResponse(q, 0x1A2B)
        assertEquals(0x1A, r[0].toInt() and 0xFF)
        assertEquals(0x2B, r[1].toInt() and 0xFF)
        assertEquals(0x81, r[2].toInt() and 0xFF)
        assertEquals(0x83, r[3].toInt() and 0xFF)
        assertEquals(0, r[4].toInt()); assertEquals(1, r[5].toInt())
        // AN/NS/AR zero
        for (i in 6..11) assertEquals(0, r[i].toInt())
        assertArrayEquals(q.copyOfRange(12, q.size), r.copyOfRange(12, r.size))
    }

    @Test
    fun `buildIpv4UdpPacket builds valid packet and checksum`() {
        val payload = makeDnsQuery(0x1234, "example.com")
        val pkt = DnsPacketUtils.buildIpv4UdpPacket("10.0.0.2", "10.0.0.1", 53, 43210, payload)
        assertEquals(20 + 8 + payload.size, pkt.size)
        assertEquals(0x45, pkt[0].toInt() and 0xFF)
        assertEquals(17, pkt[9].toInt() and 0xFF)
        val totalLen = DnsPacketUtils.readU16(pkt, 2)
        assertEquals(pkt.size, totalLen)
        assertEquals("10.0.0.2", DnsPacketUtils.bytesToIpv4(pkt, 12))
        assertEquals("10.0.0.1", DnsPacketUtils.bytesToIpv4(pkt, 16))
        val sport = DnsPacketUtils.readU16(pkt, 20)
        val dport = DnsPacketUtils.readU16(pkt, 22)
        val ulen = DnsPacketUtils.readU16(pkt, 24)
        val ucsum = DnsPacketUtils.readU16(pkt, 26)
        assertEquals(53, sport); assertEquals(43210, dport)
        assertEquals(8 + payload.size, ulen)
        assertEquals(0, ucsum)
        assertArrayEquals(payload, pkt.copyOfRange(28, pkt.size))
        // checksum over header including checksum field should fold to 0xFFFF
        assertEquals(0, DnsPacketUtils.ipChecksum(pkt, 0, 20))
    }

    @Test
    fun `parseDnsDomain parses normal and compressed-pointer names`() {
        val q = makeDnsQuery(0xBEEF, "tracker.example.org")
        assertEquals("tracker.example.org", DnsPacketUtils.parseDnsDomain(q, 12))
        // Message-like buffer: at offset 0 name "www.example", at offset 13 pointer to offset 4 ("example")
        val msg = byteArrayOf(
            0x03, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
            0x07, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            0x00,
            0x03, 'f'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(),
            0xC0.toByte(), 0x04
        )
        assertEquals("www.example", DnsPacketUtils.parseDnsDomain(msg, 0))
        assertEquals("foo.example", DnsPacketUtils.parseDnsDomain(msg, 13))
    }

    @Test
    fun `pendingKey separates txid and srcPort`() {
        val k1 = DnsPacketUtils.pendingKey(0x1234, 1111)
        val k2 = DnsPacketUtils.pendingKey(0x1234, 2222)
        val k3 = DnsPacketUtils.pendingKey(0x5678, 1111)
        assertTrue(k1 != k2)
        assertTrue(k1 != k3)
    }

    @Test
    fun `skipDnsDomain returns offset after qname`() {
        val q = makeDnsQuery(0x0001, "a.bcd.example")
        val end = DnsPacketUtils.skipDnsDomain(q, 12)
        assertNotNull(end)
        // end should point to QTYPE
        assertEquals(q.size - 4, end!!)
    }

    @Test
    fun `ip helpers roundtrip`() {
        val bytes = DnsPacketUtils.ipToBytes("10.0.0.2")
        assertEquals(4, bytes.size)
        assertEquals("10.0.0.2", DnsPacketUtils.bytesToIpv4(byteArrayOf(0,0,0,0,10,0,0,2), 4))
        assertEquals(10, bytes[0].toInt() and 0xFF)
        assertEquals(2, bytes[3].toInt() and 0xFF)
    }
}
