package org.aegisdroid.app.adblock

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure DNS/packet helpers used by [AegisDroidVpnService].
 * Extracted as production logic so it can be unit-tested on the JVM.
 */
object DnsPacketUtils {

    fun readU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    fun pendingKey(txId: Int, srcPort: Int): Int = ((txId and 0xFFFF) shl 16) or (srcPort and 0xFFFF)

    fun bytesToIpv4(data: ByteArray, offset: Int): String =
        "${data[offset].toInt() and 0xFF}.${data[offset + 1].toInt() and 0xFF}.${data[offset + 2].toInt() and 0xFF}.${data[offset + 3].toInt() and 0xFF}"

    fun ipToBytes(ip: String): ByteArray {
        val parts = ip.split(".")
        return ByteArray(4) { i -> (parts.getOrNull(i)?.toIntOrNull() ?: 0).toByte() }
    }

    fun parseDnsDomain(data: ByteArray, offset: Int): String? {
        val labels = ArrayList<String>()
        var current = offset
        var jumps = 0
        val visited = HashSet<Int>()
        while (current < data.size) {
            val len = data[current].toInt() and 0xFF
            if (len == 0) break
            if ((len and 0xC0) == 0xC0) {
                if (current + 1 >= data.size || jumps++ >= 10) return null
                val ptr = ((len and 0x3F) shl 8) or (data[current + 1].toInt() and 0xFF)
                if (!visited.add(ptr)) return null
                current = ptr
                continue
            }
            if (current + 1 + len > data.size) return null
            labels.add(String(data, current + 1, len, Charsets.US_ASCII))
            current += 1 + len
        }
        return if (labels.isEmpty()) null else labels.joinToString(".")
    }

    /** Returns Pair(qnameEndOffsetAfterTypeClass, cacheKey) or null. cacheKey format: "domain|qtype|qclass". */
    fun parseDnsQuestionKey(data: ByteArray, offset: Int = 12): String? {
        val domain = parseDnsDomain(data, offset) ?: return null
        val end = skipDnsDomain(data, offset) ?: return null
        if (end + 4 > data.size) return null
        val qtype = readU16(data, end)
        val qclass = readU16(data, end + 2)
        return "${domain.lowercase()}|$qtype|$qclass"
    }

    fun withTxId(response: ByteArray, txId: Int): ByteArray {
        if (response.size < 2) return response
        val copy = response.copyOf()
        copy[0] = ((txId ushr 8) and 0xFF).toByte()
        copy[1] = (txId and 0xFF).toByte()
        return copy
    }

    fun skipDnsDomain(data: ByteArray, offset: Int): Int? {
        var current = offset
        var jumps = 0
        while (current < data.size) {
            val len = data[current].toInt() and 0xFF
            if (len == 0) return current + 1
            if ((len and 0xC0) == 0xC0) return if (current + 1 < data.size) current + 2 else null
            if (jumps++ > 100) return null
            current += 1 + len
        }
        return null
    }

    fun buildDnsNxDomainResponse(query: ByteArray, txId: Int): ByteArray {
        val resp = ByteBuffer.allocate(maxOf(512, query.size))
        resp.order(ByteOrder.BIG_ENDIAN)
        resp.putShort((txId and 0xFFFF).toShort())
        resp.putShort(0x8183.toShort()) // QR=1, RD=1, RA=1, RCODE=NXDOMAIN
        resp.putShort(1) // QDCOUNT
        resp.putShort(0); resp.putShort(0); resp.putShort(0)
        // copy question
        var offset = 12
        while (offset < query.size) {
            val len = query[offset].toInt() and 0xFF
            if (len == 0) { offset += 1; break }
            if ((len and 0xC0) == 0xC0) { offset += 2; break }
            offset += 1 + len
        }
        val qEnd = minOf(offset + 4, query.size)
        if (query.size > 12) {
            resp.put(query, 12, qEnd - 12)
        }
        return resp.array().copyOf(resp.position())
    }

    fun ipChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        while (i < offset + length - 1) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < offset + length) sum += (data[i].toInt() and 0xFF) shl 8
        while ((sum shr 16) != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    fun buildIpv4UdpPacket(srcIp: String, dstIp: String, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
        val ipHeaderLen = 20
        val udpHeaderLen = 8
        val totalLen = ipHeaderLen + udpHeaderLen + payload.size
        val buf = ByteBuffer.allocate(totalLen)
        buf.order(ByteOrder.BIG_ENDIAN)
        // IP header
        buf.put(0x45.toByte()) // v4, IHL=5
        buf.put(0)
        buf.putShort(totalLen.toShort())
        buf.putShort(0) // identification
        buf.putShort(0x4000.toShort()) // DF
        buf.put(64.toByte()) // TTL
        buf.put(17.toByte()) // UDP
        buf.putShort(0) // checksum placeholder
        buf.put(ipToBytes(srcIp))
        buf.put(ipToBytes(dstIp))
        val ipCsum = ipChecksum(buf.array(), 0, ipHeaderLen)
        buf.putShort(10, ipCsum.toShort())
        // UDP header
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putShort((udpHeaderLen + payload.size).toShort())
        buf.putShort(0) // checksum (optional for IPv4; 0 is valid)
        buf.put(payload)
        return buf.array()
    }
}
