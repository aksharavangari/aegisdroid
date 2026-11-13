package org.aegisdroid.app.adblock

/**
 * Pending DNS request metadata (complete client identity for response delivery).
 */
data class PendingDnsRequest(
    val key: Int,
    val txId: Int,
    val srcIp: String,
    val srcPort: Int,
    val dstIp: String,
    val dstPort: Int,
    val timestamp: Long,
    val cacheKey: String? = null
)

/**
 * Thread-safe DNS response correlation store.
 *
 * Stores requests by full pending key and indexes by txId so responses (which only
 * carry txId) can be resolved deterministically to the complete stored client info.
 * Removal is always by exact full key from both structures.
 */
class DnsCorrelationStore {
    private val lock = Any()
    private val byKey = LinkedHashMap<Int, PendingDnsRequest>()
    private val keysByTxId = HashMap<Int, ArrayDeque<Int>>()

    fun register(request: PendingDnsRequest): PendingDnsRequest? = synchronized(lock) {
        val previous = byKey.put(request.key, request)
        if (previous != null) {
            removeKeyFromTxIndex(previous.txId, previous.key)
        }
        val q = keysByTxId.getOrPut(request.txId) { ArrayDeque() }
        // preserve insertion order for deterministic FIFO resolution
        q.remove(request.key)
        q.addLast(request.key)
        previous
    }

    /**
     * Resolve and remove the oldest (FIFO) non-expired pending request for [txId].
     * Returns null if none found. Always removes by exact full key.
     */
    fun resolve(txId: Int, nowMs: Long, ttlMs: Long): PendingDnsRequest? = synchronized(lock) {
        val q = keysByTxId[txId] ?: return null
        while (q.isNotEmpty()) {
            val key = q.removeFirst()
            val req = byKey.remove(key)
            if (req == null) continue
            if (q.isEmpty()) keysByTxId.remove(txId)
            if (nowMs - req.timestamp > ttlMs) {
                // expired; continue searching for a valid candidate
                continue
            }
            return req
        }
        keysByTxId.remove(txId)
        null
    }

    /** Remove a specific pending request by exact full key (expiry/send-failure/cleanup). */
    fun removeByKey(key: Int): PendingDnsRequest? = synchronized(lock) {
        val req = byKey.remove(key) ?: return null
        removeKeyFromTxIndex(req.txId, key)
        req
    }

    fun clear(): Int = synchronized(lock) {
        val count = byKey.size
        byKey.clear()
        keysByTxId.clear()
        count
    }

    /** Remove expired entries; returns number removed. */
    fun pruneExpired(nowMs: Long, ttlMs: Long): Int = synchronized(lock) {
        var removed = 0
        val it = byKey.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value.timestamp > ttlMs) {
                val req = entry.value
                it.remove()
                removeKeyFromTxIndex(req.txId, req.key)
                removed++
            }
        }
        removed
    }

    fun size(): Int = synchronized(lock) { byKey.size }

    fun snapshotKeysByTxId(txId: Int): List<Int> = synchronized(lock) {
        keysByTxId[txId]?.toList() ?: emptyList()
    }

    private fun removeKeyFromTxIndex(txId: Int, key: Int) {
        val q = keysByTxId[txId] ?: return
        q.remove(key)
        if (q.isEmpty()) keysByTxId.remove(txId)
    }
}
