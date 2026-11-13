package org.aegisdroid.app.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsCorrelationStoreTest {

    private fun req(tx: Int, srcPort: Int, srcIp: String = "10.0.0.1", ts: Long = 1000L): PendingDnsRequest {
        val key = DnsPacketUtils.pendingKey(tx, srcPort)
        return PendingDnsRequest(key, tx, srcIp, srcPort, "10.0.0.2", 53, ts)
    }

    @Test
    fun `resolve returns complete stored request and removes exact full key`() {
        val store = DnsCorrelationStore()
        val r = req(0x1234, 40001, "10.0.0.5")
        store.register(r)
        val resolved = store.resolve(0x1234, nowMs = 1500L, ttlMs = 5000L)
        assertNotNull(resolved)
        assertEquals(r.key, resolved!!.key)
        assertEquals("10.0.0.5", resolved.srcIp)
        assertEquals(40001, resolved.srcPort)
        assertEquals("10.0.0.2", resolved.dstIp)
        assertEquals(53, resolved.dstPort)
        assertEquals(0, store.size())
        assertNull(store.resolve(0x1234, 1600L, 5000L))
    }

    @Test
    fun `same txid different clients resolved deterministically by fifo with correct client info`() {
        val store = DnsCorrelationStore()
        val a = req(0x7777, 30001, "10.0.0.10", ts = 1000L)
        val b = req(0x7777, 30002, "10.0.0.11", ts = 1100L)
        store.register(a)
        store.register(b)
        val r1 = store.resolve(0x7777, 1200L, 5000L)
        val r2 = store.resolve(0x7777, 1200L, 5000L)
        assertNotNull(r1); assertNotNull(r2)
        assertEquals(a.key, r1!!.key)
        assertEquals("10.0.0.10", r1.srcIp)
        assertEquals(30001, r1.srcPort)
        assertEquals(b.key, r2!!.key)
        assertEquals("10.0.0.11", r2.srcIp)
        assertEquals(30002, r2.srcPort)
        assertEquals(0, store.size())
        assertTrue(store.snapshotKeysByTxId(0x7777).isEmpty())
    }

    @Test
    fun `removeByKey removes exact entry without corrupting other txid entries`() {
        val store = DnsCorrelationStore()
        val a = req(0x2222, 50001, ts = 1000L)
        val b = req(0x2222, 50002, ts = 1100L)
        store.register(a); store.register(b)
        val removed = store.removeByKey(a.key)
        assertNotNull(removed)
        assertEquals(1, store.size())
        val resolved = store.resolve(0x2222, 1200L, 5000L)
        assertNotNull(resolved)
        assertEquals(b.key, resolved!!.key)
        assertEquals(0, store.size())
    }

    @Test
    fun `expired entries are skipped and removed`() {
        val store = DnsCorrelationStore()
        val old = req(0x3333, 1, ts = 0L)
        val fresh = req(0x3333, 2, ts = 5000L)
        store.register(old); store.register(fresh)
        val resolved = store.resolve(0x3333, nowMs = 6000L, ttlMs = 2000L)
        assertNotNull(resolved)
        assertEquals(fresh.key, resolved!!.key)
        assertEquals(0, store.size())
    }

    @Test
    fun `pruneExpired and clear remove all state`() {
        val store = DnsCorrelationStore()
        store.register(req(1, 10, ts = 0L))
        store.register(req(1, 11, ts = 0L))
        store.register(req(2, 20, ts = 10_000L))
        val pruned = store.pruneExpired(nowMs = 6000L, ttlMs = 1000L)
        assertEquals(2, pruned)
        assertEquals(1, store.size())
        store.clear()
        assertEquals(0, store.size())
        assertNull(store.resolve(2, 10_000L, 5000L))
    }

    @Test
    fun `unmatched resolve returns null without corruption`() {
        val store = DnsCorrelationStore()
        store.register(req(0xAAAA, 9))
        assertNull(store.resolve(0xBBBB, 1500L, 5000L))
        assertEquals(1, store.size())
        assertNotNull(store.resolve(0xAAAA, 1500L, 5000L))
    }
}
