package org.aegisdroid.app.adblock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.preference.PreferenceManager
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketException
import java.net.URL
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * AegisDroidVpnService - Local DNS filtering VPN service (DNS-only routing).
 *
 * Routes only DNS traffic through the VPN TUN interface so that normal application
 * traffic (web browsing, messaging, games, media, etc.) continues to use the regular
 * network path unchanged. Intercepts UDP DNS queries (port 53), blocks requests
 * matching configured/verified third-party ad/tracker domains, and forwards allowed
 * queries to upstream resolvers with responses delivered back to the originating app.
 *
 * Connectivity-first principles:
 * - Unknown domains are allowed/forwarded by default.
 * - Essential domains and allowlist take precedence over blocking.
 * - DNS forwarding failures are diagnostics, never counted as successful blocking.
 * - On pipeline/lifecycle/protection failures, the service stops/cleans up to avoid DNS black holes.
 *
 * No HTTPS interception, no TLS interception, no traffic content inspection.
 * No certificate installation. No arbitrary code download/execution.
 *
 * Limitations:
 *   - DNS filtering cannot block all pop-up or in-app ads.
 *   - First-party ads, hardcoded IP addresses, encrypted DNS (DoH/DoT), and ads
 *     served from shared content domains may bypass filtering.
 *   - YouTube ads are not blocked (YouTube compatibility preserved).
 *   - IPv6 DNS/traffic is not filtered by this DNS-only IPv4 VPN path.
 *   - TCP DNS through the VPN DNS path may not be fully handled; clients typically use UDP.
 */
class AegisDroidVpnService : VpnService() {

    companion object {
        private const val TAG = "AegisDroidVpn"

        // DNS-only VPN: route only this virtual DNS server address through TUN
        private const val VPN_DNS_ADDRESS = "10.0.0.2"
        private const val VPN_DNS_PREFIX = 32
        private const val VPN_MTU = 1500

        // Upstream DNS resolvers (numeric IPs; avoid name resolution during init)
        private val UPSTREAM_DNS: List<InetAddress> by lazy {
            listOfNotNull(
                parseNumericInetAddress("1.1.1.1"),
                parseNumericInetAddress("8.8.8.8"),
                parseNumericInetAddress("1.0.0.1")
            ).ifEmpty { listOf(InetAddress.getLoopbackAddress()) }
        }

        private fun parseNumericInetAddress(ip: String): InetAddress? = try {
            val parts = ip.split(".")
            if (parts.size != 4) null else {
                val bytes = ByteArray(4) { i ->
                    val v = parts[i].toInt()
                    if (v !in 0..255) throw IllegalArgumentException("octet")
                    v.toByte()
                }
                InetAddress.getByAddress(bytes)
            }
        } catch (_: Exception) { null }

        private const val DNS_PORT = 53
        private const val DOH_PORT = 443
        private const val PENDING_TTL_MS = 5000L
        private const val WORKER_JOIN_TIMEOUT_MS = 1500L

        // Fallbacks only if config asset/cache unavailable or invalid
        private val FALLBACK_DOH_RESOLVERS = setOf(
            "1.1.1.1", "1.0.0.1",
            "8.8.8.8", "8.8.4.4",
            "9.9.9.9", "149.112.112.112",
            "208.67.222.222", "208.67.220.220"
        )
        private val FALLBACK_ALLOWLIST = listOf(
            "youtube.com", "googlevideo.com", "ytimg.com", "youtu.be",
            "android.com", "google.com", "gstatic.com", "googleapis.com",
            "microsoft.com", "windowsupdate.com", "apple.com", "icloud.com",
            "github.com", "f-droid.org", "whatsapp.com", "whatsapp.net",
            "wikipedia.org", "wikimedia.org"
        )
        private const val BLOCKLIST_CACHE_FILE = "ad_domains_cache.json"
        private const val BLOCKLIST_BACKUP_FILE = "ad_domains_cache.prev.json"
        private const val BLOCKLIST_TMP_FILE = "ad_domains_cache.tmp.json"
        private const val PREFS_BLOCKLIST_UPDATE_SOURCE = "adblock_update_source"
        private const val PREFS_BLOCKLIST_LAST_UPDATE = "adblock_last_update"
        private const val PREFS_BLOCKLIST_LAST_STATUS = "adblock_last_update_status"
        private const val PREFS_BLOCKLIST_LAST_ERROR = "adblock_last_update_error"
        private const val PREFS_BLOCKLIST_UPDATE_ENABLED = "adblock_update_enabled"
        private const val PREFS_BLOCKLIST_UPDATE_HISTORY = "adblock_update_history"
        private const val MAX_BLOCKLIST_BYTES = 2 * 1024 * 1024
        private const val UPDATE_MIN_INTERVAL_MS = 24L * 60L * 60L * 1000L
        private const val MAX_UPDATE_HISTORY = 10

        // Shared preferences keys
        private const val PREFS_PROTECTION_ENABLED = "adblock_protection_enabled"
        private const val PREFS_BLOCK_COUNT = "adblock_block_count"
        private const val PREFS_ALLOW_COUNT = "adblock_allow_count"
        private const val PREFS_BLOCK_DOH = "adblock_block_doh"
        private const val PREFS_FILTER_PROFILE = "adblock_filter_profile"

        // Notification
        private const val NOTIFICATION_CHANNEL_ID = "aegisdroid_vpn"
        private const val NOTIFICATION_ID = 1

        @Volatile private var instance: AegisDroidVpnService? = null

        @JvmStatic fun getInstance(): AegisDroidVpnService? = instance
        @JvmStatic fun getBlocklist(): List<DomainEntry> = instance?.getBlocklistInternal() ?: emptyList()
        @JvmStatic fun getAllowlist(): List<DomainEntry> = instance?.getAllowlistInternal() ?: emptyList()
        @JvmStatic fun removeFromBlocklist(domain: String) { instance?.removeFromBlocklistInternal(domain) }
        @JvmStatic fun removeFromAllowlist(domain: String) { instance?.removeFromAllowlistInternal(domain) }
        @JvmStatic fun addToBlocklist(domain: String) { instance?.addToBlocklistInternal(domain) }
        @JvmStatic fun addToAllowlist(domain: String) { instance?.addToAllowlistInternal(domain) }
        @JvmStatic fun getBlockCount(): Long = instance?.blockCount?.get() ?: 0
        @JvmStatic fun getAllowCount(): Long = instance?.allowCount?.get() ?: 0
        @JvmStatic fun getRecentBlocked(): List<String> = instance?.getRecentBlockedInternal() ?: emptyList()
        @JvmStatic fun getRecentAllowed(): List<String> = instance?.getRecentAllowedInternal() ?: emptyList()
        @JvmStatic fun isProtectionEnabled(): Boolean = instance?.protectionEnabled?.get() ?: false
        @JvmStatic fun isVpnRunning(): Boolean = instance?.isRunning?.get() ?: false
        @JvmStatic fun isBlockDohEnabled(): Boolean = instance?.blockDoH?.get() ?: false
        @JvmStatic fun clearLogs() { instance?.clearLogsInternal() }
        @JvmStatic fun getDiagnosticsSnapshot(): String = instance?.getDiagnosticsSnapshotInternal() ?: ""
        @JvmStatic fun getLastUpdateStatus(): String = instance?.lastUpdateStatus?.get() ?: "unknown"
        @JvmStatic fun getLastUpdateError(): String = instance?.lastUpdateError?.get() ?: ""
        @JvmStatic fun getUpdateHistory(): List<String> = instance?.getUpdateHistoryInternal() ?: emptyList()
        @JvmStatic fun getBlocklistStatusSummary(): String = instance?.getBlocklistStatusSummaryInternal() ?: ""
        @JvmStatic fun getConfiguredUpdateSource(): String = instance?.getConfiguredUpdateSourceInternal() ?: ""
        @JvmStatic fun isUpdateEnabled(): Boolean = instance?.isUpdateEnabledInternal() ?: false
        @JvmStatic fun setTrustedUpdateSource(url: String?, enabled: Boolean) { instance?.setTrustedUpdateSourceInternal(url, enabled) }
        @JvmStatic fun triggerBlocklistRefresh(force: Boolean = true) { instance?.triggerBlocklistRefreshInternal(force) }
        @JvmStatic fun rollbackBlocklist(): Boolean = instance?.rollbackBlocklistInternal() ?: false
        @JvmStatic fun getFilterProfile(): String = instance?.filterProfile ?: "balanced"
        @JvmStatic fun setFilterProfile(profile: String) { instance?.setFilterProfileInternal(profile) }
    }

    // Threading
    private lateinit var handlerThread: HandlerThread
    private lateinit var handler: Handler
    @Volatile private var protectionThread: Thread? = null
    @Volatile private var dnsResponseThread: Thread? = null

    // Lifecycle/session (serialized on handler for transitions; generation for worker safety)
    private val lifecycle = VpnSessionController()
    private val activeGeneration = AtomicLong(0)
    private val emergencyStopInProgress = AtomicBoolean(false)
    private val teardownRequested = AtomicBoolean(false)

    // State
    private val isRunning = AtomicBoolean(false)
    private val protectionEnabled = AtomicBoolean(false)
    @Volatile private var vpnInterface: ParcelFileDescriptor? = null
    @Volatile private var upstreamUdpSocket: DatagramSocket? = null
    @Volatile private var tunOutput: FileOutputStream? = null

    // Stats
    private val blockCount = AtomicLong(0)
    private val allowCount = AtomicLong(0)
    private val blockedDomains = ConcurrentLinkedQueue<String>()
    private val allowedDomains = ConcurrentLinkedQueue<String>()
    private val maxRecentEntries = 100
    private val dohBlockedCount = AtomicLong(0)
    // Diagnostics
    private val forwardedQueries = AtomicLong(0)
    private val deliveredResponses = AtomicLong(0)
    private val droppedPackets = AtomicLong(0)
    private val upstreamFailures = AtomicLong(0)
    private val invalidQueries = AtomicLong(0)
    private val lastUpdateStatus = java.util.concurrent.atomic.AtomicReference("not-attempted")
    private val lastUpdateError = java.util.concurrent.atomic.AtomicReference("")
    @Volatile private var lastParseDiagnostics: ParseDiagnostics = ParseDiagnostics()
    private val updateHistory = ConcurrentLinkedQueue<String>()
    private val updateEnabled = AtomicBoolean(true)

    // Domain matching / config (Phase 2/3 engine)
    private val blocklist = ConcurrentHashMap<String, DomainEntry>()
    private val allowlist = ConcurrentHashMap<String, DomainEntry>()
    @Volatile private var dohResolvers: Set<String> = FALLBACK_DOH_RESOLVERS
    @Volatile private var configuredUpdateSource: String = ""
    @Volatile private var allowlistDomainSet: Set<String> = emptySet()
    @Volatile private var essentialExtraDomainSet: Set<String> = emptySet()

    // Pending UDP DNS correlation (full-key + txId index)
    private val dnsCorrelation = DnsCorrelationStore()

    // Simple DNS response cache for forwarded (allowed/unknown) queries (Phase D/H)
    // Key: "domain|qtype|qclass", Value: Pair<responseBytes(txId=0), expiresAtMs>
    private val dnsCache = ConcurrentHashMap<String, Pair<ByteArray, Long>>()
    private val dnsCacheTtlMs = 30_000L
    private val dnsCacheMaxEntries = 256
    private val dnsCacheHits = AtomicLong(0)
    private val dnsCacheMisses = AtomicLong(0)

    // Network transition handling (best-effort, safe): rebind upstream socket on default network changes.
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var tcpDnsDropped: AtomicLong = AtomicLong(0)


    private var prefs: SharedPreferences? = null
    private var blockDoH = AtomicBoolean(false)
    @Volatile private var filterProfile: String = "balanced"

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = PreferenceManager.getDefaultSharedPreferences(this)
        loadState()
        loadBlocklist()
        loadAllowlist()

        handlerThread = HandlerThread("AegisDroidVpn", android.os.Process.THREAD_PRIORITY_BACKGROUND)
        handlerThread.start()
        handler = Handler(handlerThread.looper)

        postOrRun({ refreshBlocklistFromTrustedSourceIfConfigured(force = false) }, "refreshBlocklist")
    }

    override fun onDestroy() {
        teardownRequested.set(true)
        instance = null
        // Direct coordinated cleanup (independent of further posts)
        runSerializedStop(reason = "onDestroy", userInitiated = false, fromTeardown = true)
        try { handlerThread.quitSafely() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onRevoke() {
        Log.w(TAG, "VPN revoked by system; performing explicit cleanup")
        teardownRequested.set(true)
        requestStop(reason = "onRevoke", fromTeardown = true)
        super.onRevoke()
    }

    override fun onBind(intent: android.content.Intent?): IBinder? = null

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "org.aegisdroid.app.adblock.START" -> requestStart()
            "org.aegisdroid.app.adblock.STOP" -> requestStop("action:STOP", fromTeardown = false)
            "org.aegisdroid.app.adblock.TOGGLE" -> requestToggle()
            "org.aegisdroid.app.adblock.CLEAR_LOGS" -> clearLogsInternal()
            "org.aegisdroid.app.adblock.TOGGLE_DOH" -> {
                blockDoH.set(!blockDoH.get()); savePrefs()
            }
            "org.aegisdroid.app.adblock.REFRESH_BLOCKLIST" -> {
                triggerBlocklistRefreshInternal(force = true)
            }
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------------
    // Serialized lifecycle control (Phase 1 reliability + Phase 2 safe recovery)
    // ---------------------------------------------------------------------

    private fun requestStart() {
        postOrRun({ handleStartOnHandler() }, "requestStart", critical = true)
    }

    private fun requestStop(reason: String, fromTeardown: Boolean) {
        postOrRun({ handleStopOnHandler(reason, fromTeardown) }, "requestStop:$reason", critical = true)
    }

    private fun requestToggle() {
        postOrRun({
            when (lifecycle.state) {
                VpnLifecycleState.RUNNING, VpnLifecycleState.STARTING -> handleStopOnHandler("action:TOGGLE", fromTeardown = false)
                VpnLifecycleState.STOPPING -> {
                    // explicit toggle intent while stopping: converge to stopped (cancel coalesced restart)
                    lifecycle.beginStopping(clearRestartIntent = true)
                    handleStopOnHandler("action:TOGGLE", fromTeardown = false)
                }
                VpnLifecycleState.STOPPED -> handleStartOnHandler()
            }
        }, "requestToggle", critical = true)
    }

    private fun handleStartOnHandler() {
        if (teardownRequested.get() || !isHandlerAlive()) {
            Log.w(TAG, "Ignoring start: teardown/handler unavailable")
            return
        }
        when (val decision = lifecycle.decideStart()) {
            is StartDecision.IgnoreAlreadyActive -> {
                Log.i(TAG, "Start ignored: VPN already ${lifecycle.state}")
                return
            }
            is StartDecision.CoalesceRestart -> {
                Log.i(TAG, "Start coalesced: restart will run after stop (gen=${decision.targetGeneration})")
                return
            }
            StartDecision.Proceed -> {
                val gen = lifecycle.beginStarting()
                activeGeneration.set(gen)
                startVpnSession(gen)
            }
        }
    }

    private fun handleStopOnHandler(reason: String, fromTeardown: Boolean) {
        if (teardownRequested.get() && fromTeardown) {
            // proceed with terminal cleanup
        }
        // For explicit/user/teardown stops, do not preserve coalesced restart.
        val shouldStop = lifecycle.beginStopping(clearRestartIntent = true) || lifecycle.state != VpnLifecycleState.STOPPED
        if (!shouldStop && lifecycle.state == VpnLifecycleState.STOPPED) {
            Log.i(TAG, "Stop ignored: already stopped ($reason)")
            return
        }
        val gen = activeGeneration.get()
        Log.i(TAG, "Stopping VPN ($reason), gen=$gen")
        stopVpnSession(gen, fromTeardown = fromTeardown)
    }

    private fun handleCoalescedStopForRestart(gen: Long, reason: String) {
        if (!lifecycle.beginStopping(clearRestartIntent = false) && lifecycle.state == VpnLifecycleState.STOPPED) return
        Log.i(TAG, "Stopping VPN for coalesced restart ($reason), gen=$gen")
        stopVpnSession(gen, fromTeardown = false)
    }

    private fun runSerializedStop(reason: String, userInitiated: Boolean, fromTeardown: Boolean) {
        if (Looper.myLooper() == handlerLooperSafe()) {
            handleStopOnHandler(reason, fromTeardown)
        } else {
            val posted = postOrRun({ handleStopOnHandler(reason, fromTeardown) }, "runSerializedStop:$reason", critical = true)
            if (!posted) {
                emergencyCleanup("runSerializedStop-post-failed:$reason")
            }
        }
    }

    private fun isHandlerAlive(): Boolean = try {
        ::handlerThread.isInitialized && handlerThread.isAlive && handlerThread.looper != null
    } catch (_: Exception) { false }

    private fun handlerLooperSafe(): Looper? = try { if (::handler.isInitialized) handler.looper else null } catch (_: Exception) { null }

    /** Post to handler; if unavailable and critical, perform emergency cleanup to avoid broken VPN state. */
    private fun postOrRun(action: () -> Unit, tag: String, critical: Boolean = false): Boolean {
        return try {
            if (!::handler.isInitialized || !isHandlerAlive() || (teardownRequested.get() && critical && tag.startsWith("requestStart"))) {
                if (critical) {
                    Log.e(TAG, "Handler unavailable for critical action: $tag")
                    emergencyCleanup("handler-unavailable:$tag")
                }
                false
            } else {
                val posted = handler.post {
                    try { action() } catch (e: Exception) { Log.e(TAG, "Handler action failed: $tag", e) }
                }
                if (!posted && critical) {
                    Log.e(TAG, "handler.post failed for critical action: $tag")
                    emergencyCleanup("post-failed:$tag")
                }
                posted
            }
        } catch (e: Exception) {
            Log.e(TAG, "postOrRun exception: $tag", e)
            if (critical) emergencyCleanup("post-exception:$tag")
            false
        }
    }

    private fun postDelayedOrDrop(delayMs: Long, tag: String, action: () -> Unit): Boolean {
        return try {
            if (!::handler.isInitialized || !isHandlerAlive()) return false
            handler.postDelayed({
                try { action() } catch (_: Exception) {}
            }, delayMs)
        } catch (_: Exception) { false }
    }

    // ---------------------------------------------------------------------
    // Start/stop session
    // ---------------------------------------------------------------------

    private fun startVpnSession(gen: Long) {
        if (!lifecycle.isGenerationCurrent(gen)) {
            Log.i(TAG, "Skipping stale start session gen=$gen current=${activeGeneration.get()}")
            return
        }
        // Ensure any previous resources are gone before establishing a new session
        cleanupSessionResources(joinWorkers = false)
        try {
            val builder = Builder()
                .setSession("AegisDroid Ad Blocking")
                .addAddress(VPN_DNS_ADDRESS, VPN_DNS_PREFIX)
                .addDnsServer(VPN_DNS_ADDRESS)
                .addRoute(VPN_DNS_ADDRESS, VPN_DNS_PREFIX)
                .setMtu(VPN_MTU)
                .setBlocking(true)

            val pfd = builder.establish()
            if (pfd == null) {
                Log.e(TAG, "Failed to establish VPN: null interface (permission missing or revoked?)")
                failStart(gen, "null-interface")
                return
            }
            if (!lifecycle.isGenerationCurrent(gen)) {
                try { pfd.close() } catch (_: Exception) {}
                Log.w(TAG, "Start aborted: generation changed after establish gen=$gen")
                return
            }
            vpnInterface = pfd
            if (!startDnsPipeline(gen)) {
                // startDnsPipeline performs fail-closed cleanup/stop on failure
                return
            }
            isRunning.set(true)
            protectionEnabled.set(true)
            lifecycle.markRunning()
            savePrefs()
            startForegroundService()
            Log.i(TAG, "VPN started (DNS-only). gen=$gen")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start VPN gen=$gen", e)
            upstreamFailures.incrementAndGet()
            failStart(gen, "exception")
        }
    }

    private fun failStart(gen: Long, reason: String) {
        if (activeGeneration.get() == gen) {
            isRunning.set(false)
            protectionEnabled.set(false)
            lifecycle.forceStopped()
            savePrefs()
            cleanupSessionResources(joinWorkers = false)
            val wantedRestart = lifecycle.markStopped()
            Log.w(TAG, "VPN start failed ($reason), gen=$gen restart=$wantedRestart")
            if (wantedRestart && !teardownRequested.get()) {
                postOrRun({ handleStartOnHandler() }, "coalescedRestartAfterFail")
            }
        } else {
            cleanupSessionResources(joinWorkers = false)
        }
    }

    private fun stopVpnSession(gen: Long, fromTeardown: Boolean) {
        // Mark state flags early to unblock workers
        protectionEnabled.set(false)
        isRunning.set(false)
        val joinWorkers = !fromTeardown
        cleanupSessionResources(joinWorkers = joinWorkers)
        dnsCorrelation.clear()
        dnsCache.clear()
        savePrefs()
        try { stopForeground(true) } catch (_: Exception) {}
        val wantedRestart = lifecycle.markStopped()
        Log.i(TAG, "VPN stopped gen=$gen restart=$wantedRestart teardown=$fromTeardown")
        if (wantedRestart && !teardownRequested.get()) {
            postOrRun({ handleStartOnHandler() }, "coalescedRestart")
        }
    }

    /**
     * Coordinated, idempotent resource shutdown.
     * Unblocks workers, closes socket/PFD/streams, clears refs, optionally joins workers briefly.
     */
    private fun cleanupSessionResources(joinWorkers: Boolean) {
        // Unblock response reader
        val sock = upstreamUdpSocket
        upstreamUdpSocket = null
        try { sock?.close() } catch (_: Exception) {}

        // Unblock TUN read loop and writers
        val out = tunOutput
        tunOutput = null
        try { out?.close() } catch (_: Exception) {}
        val pfd = vpnInterface
        vpnInterface = null
        try { pfd?.close() } catch (_: Exception) {}

        if (joinWorkers && Looper.myLooper() != handlerLooperSafe()) {
            joinWorkerQuietly(protectionThread, "dnsLoop")
            joinWorkerQuietly(dnsResponseThread, "dnsReader")
        }
        // Clear thread refs (threads may exit asynchronously)
        protectionThread = null
        dnsResponseThread = null
    }

    private fun joinWorkerQuietly(thread: Thread?, name: String) {
        if (thread == null) return
        try {
            if (thread.isAlive && thread !== Thread.currentThread()) {
                thread.join(WORKER_JOIN_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Worker join issue ($name)", e)
        }
    }

    /** Emergency, thread-safe best-effort cleanup when handler/lifecycle path unavailable. */
    @Synchronized
    private fun emergencyCleanup(reason: String) {
        if (!emergencyStopInProgress.compareAndSet(false, true)) {
            return
        }
        try {
            Log.e(TAG, "Emergency cleanup: $reason")
            protectionEnabled.set(false)
            isRunning.set(false)
            lifecycle.forceStopped()
            try { upstreamUdpSocket?.close() } catch (_: Exception) {}
            upstreamUdpSocket = null
            try { tunOutput?.close() } catch (_: Exception) {}
            tunOutput = null
            try { vpnInterface?.close() } catch (_: Exception) {}
            vpnInterface = null
            dnsCorrelation.clear()
        dnsCache.clear()
            try { stopForeground(true) } catch (_: Exception) {}
        } catch (e: Exception) {
            Log.e(TAG, "Emergency cleanup error", e)
        } finally {
            emergencyStopInProgress.set(false)
        }
    }

    private fun requestStopFromWorker(gen: Long, reason: String) {
        if (gen != activeGeneration.get()) {
            Log.i(TAG, "Ignoring stale worker stop request gen=$gen current=${activeGeneration.get()} ($reason)")
            return
        }
        if (teardownRequested.get()) {
            emergencyCleanup("teardown-worker-stop:$reason")
            return
        }
        val posted = postOrRun({ handleStopOnHandler("worker:$reason", fromTeardown = false) }, "workerStop:$reason", critical = true)
        if (!posted) {
            emergencyCleanup("worker-stop-post-failed:$reason")
        }
    }

    // ---------------------------------------------------------------------
    // Network transition handling (best-effort, safe)
    // ---------------------------------------------------------------------

    private fun registerNetworkCallbackSafe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onDefaultNetworkChanged("available")
                }
                override fun onLost(network: Network) {
                    onDefaultNetworkChanged("lost")
                }
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    // no-op; availability/loss is sufficient for socket refresh
                }
            }
            networkCallback = cb
            cm.registerDefaultNetworkCallback(cb)
            Log.i(TAG, "Registered default network callback")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callback (non-fatal)", e)
        }
    }

    private fun unregisterNetworkCallbackSafe() {
        val cb = networkCallback ?: return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) cm.unregisterNetworkCallback(cb)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister network callback", e)
        } finally {
            networkCallback = null
        }
    }

    @Synchronized
    private fun onDefaultNetworkChanged(reason: String) {
        val gen = activeGeneration.get()
        if (!shouldRunSession(gen)) return
        try {
            // Best-effort: refresh upstream UDP socket so it binds to current network path.
            val old = upstreamUdpSocket
            val sock = DatagramSocket().apply {
                soTimeout = 3000
                val protectedOk = protect(this)
                Log.i(TAG, "Rebound upstream UDP socket on network $reason, protected=$protectedOk gen=$gen")
                if (VpnStartupPolicy.shouldAbortOnProtectFailure(protectedOk)) {
                    try { close() } catch (_: Exception) {}
                    throw IOException("protect() failed on network change")
                }
            }
            upstreamUdpSocket = sock
            try { old?.close() } catch (_: Exception) {}
            dnsCache.clear() // avoid stale cached responses across network transitions
        } catch (e: Exception) {
            upstreamFailures.incrementAndGet()
            Log.w(TAG, "Network transition socket refresh failed ($reason); continuing with existing socket/session", e)
        }
    }

    // ---------------------------------------------------------------------
    // DNS pipeline
    // ---------------------------------------------------------------------

    private fun startDnsPipeline(gen: Long): Boolean {
        val pfd = vpnInterface ?: run {
            Log.e(TAG, "startDnsPipeline: no VPN interface")
            failStart(gen, "no-pfd")
            return false
        }
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        tunOutput = output

        // Upstream UDP socket for DNS forwarding (protected to bypass VPN / routing loops)
        val sock = try {
            DatagramSocket().apply {
                soTimeout = 3000
                val protectedOk = protect(this)
                Log.i(TAG, "Upstream UDP socket created, protected=$protectedOk, gen=$gen")
                if (VpnStartupPolicy.shouldAbortOnProtectFailure(protectedOk)) {
                    try { close() } catch (_: Exception) {}
                    throw IOException("VpnService.protect() returned false")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create/protect upstream DNS socket; aborting VPN to avoid DNS blackout", e)
            upstreamFailures.incrementAndGet()
            failStart(gen, "upstream-socket-failure")
            return false
        }
        if (!lifecycle.isGenerationCurrent(gen)) {
            try { sock.close() } catch (_: Exception) {}
            failStart(gen, "stale-before-start")
            return false
        }
        upstreamUdpSocket = sock
        startDnsResponseReader(sock, output, gen)

        val loop = Thread({
            val packet = ByteArray(VPN_MTU)
            Log.i(TAG, "DNS loop started (DNS-only). TUN fd active. gen=$gen")
            try {
                while (shouldRunSession(gen)) {
                    val length = try {
                        input.read(packet)
                    } catch (e: IOException) {
                        if (shouldRunSession(gen)) Log.w(TAG, "TUN read error", e)
                        break
                    }
                    if (length <= 0) {
                        if (length < 0) break
                        continue
                    }
                    try {
                        handleTunPacket(packet, length, output, gen)
                    } catch (e: Exception) {
                        droppedPackets.incrementAndGet()
                        Log.w(TAG, "Packet handling error", e)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "DNS loop fatal error", e)
                upstreamFailures.incrementAndGet()
            } finally {
                Log.w(TAG, "DNS loop ended. gen=$gen current=${activeGeneration.get()} fwd=$forwardedQueries delivered=$deliveredResponses dropped=$droppedPackets upFail=$upstreamFailures")
                if (gen == activeGeneration.get() && isRunning.get()) {
                    requestStopFromWorker(gen, "dns-loop-ended")
                }
            }
        }, "AegisDroidDnsLoop").also { it.isDaemon = true }
        protectionThread = loop
        loop.start()
        return true
    }

    private fun shouldRunSession(gen: Long): Boolean =
        gen == activeGeneration.get() && protectionEnabled.get() && isRunning.get() && !teardownRequested.get()

    private fun handleTunPacket(packet: ByteArray, length: Int, output: FileOutputStream, gen: Long) {
        if (length < 20) { droppedPackets.incrementAndGet(); return }
        val version = (packet[0].toInt() and 0xF0) ushr 4
        if (version != 4) {
            droppedPackets.incrementAndGet()
            return
        }
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl) { droppedPackets.incrementAndGet(); return }
        val protocol = packet[9].toInt() and 0xFF
        val srcIp = DnsPacketUtils.bytesToIpv4(packet, 12)
        val dstIp = DnsPacketUtils.bytesToIpv4(packet, 16)

        when (protocol) {
            17 -> { // UDP
                if (length < ihl + 8) { droppedPackets.incrementAndGet(); return }
                val srcPort = DnsPacketUtils.readU16(packet, ihl)
                val dstPort = DnsPacketUtils.readU16(packet, ihl + 2)
                val udpLen = DnsPacketUtils.readU16(packet, ihl + 4)
                if (dstPort == DNS_PORT) {
                    val dnsOffset = ihl + 8
                    val dnsLen = (udpLen - 8).coerceAtMost(length - dnsOffset)
                    if (dnsLen < 12) { droppedPackets.incrementAndGet(); return }
                    val dnsPayload = Arrays.copyOfRange(packet, dnsOffset, dnsOffset + dnsLen)
                    handleUdpDnsQuery(dnsPayload, srcIp, srcPort, dstIp, dstPort, output, gen)
                } else if (blockDoH.get() && dstPort == DOH_PORT && isKnownDohResolver(dstIp)) {
                    dohBlockedCount.incrementAndGet()
                    Log.d(TAG, "Blocked DoH resolver IP: $dstIp")
                } else {
                    droppedPackets.incrementAndGet()
                    Log.d(TAG, "Dropped unexpected non-DNS UDP packet to $dstIp:$dstPort")
                }
            }
            6 -> { // TCP
                handleTcpDnsPacket(packet, length, ihl, srcIp, dstIp, output)
            }
            else -> {
                droppedPackets.incrementAndGet()
            }
        }
    }

    private fun handleUdpDnsQuery(
        dnsPayload: ByteArray,
        srcIp: String, srcPort: Int,
        dstIp: String, dstPort: Int,
        output: FileOutputStream,
        gen: Long
    ) {
        if (!shouldRunSession(gen)) return
        if (dnsPayload.size < 12) {
            droppedPackets.incrementAndGet()
            invalidQueries.incrementAndGet()
            Log.w(TAG, "Drop short DNS payload len=${dnsPayload.size}")
            return
        }
        val txId = DnsPacketUtils.readU16(dnsPayload, 0)
        val flags = DnsPacketUtils.readU16(dnsPayload, 2)
        val isResponse = (flags and 0x8000) != 0
        val opcode = (flags shr 11) and 0x0F
        if (isResponse || opcode != 0) {
            droppedPackets.incrementAndGet()
            invalidQueries.incrementAndGet()
            Log.d(TAG, "Drop non-query DNS packet resp=$isResponse opcode=$opcode tx=$txId")
            return
        }
        val qd = DnsPacketUtils.readU16(dnsPayload, 4)
        if (qd < 1) {
            droppedPackets.incrementAndGet()
            invalidQueries.incrementAndGet()
            Log.w(TAG, "Drop DNS query with qdcount=0 tx=$txId")
            return
        }

        val domainRaw = DnsPacketUtils.parseDnsDomain(dnsPayload, 12)
        if (domainRaw == null) {
            invalidQueries.incrementAndGet()
            Log.w(TAG, "Unparseable DNS domain tx=$txId; forwarding without filtering")
            forwardUdpDnsQuery(dnsPayload, txId, srcIp, srcPort, dstIp, dstPort, gen)
            return
        }

        val decision = DnsFilterEngine.decide(
            rawDomain = domainRaw,
            allowlistDomains = getAllowlistMatchSet(),
            blocklistEntries = blocklist,
            essentialExtra = essentialExtraDomainSet,
            allowedBlockCategories = profileAllowedCategories(),
            requireKnownCategoryForBlock = false,
            minimumConfidenceRank = 0
        )

        if (decision.shouldBlock) {
            blockCount.incrementAndGet()
            recordBlocked(decision.normalizedDomain, decision.source, decision.category)
            try {
                val resp = DnsPacketUtils.buildDnsNxDomainResponse(dnsPayload, txId)
                val pkt = DnsPacketUtils.buildIpv4UdpPacket(dstIp, srcIp, dstPort, srcPort, resp)
                synchronized(output) { output.write(pkt); output.flush() }
                deliveredResponses.incrementAndGet()
                Log.i(TAG, "Blocked DNS domain=${decision.normalizedDomain} match=${decision.matchedDomain} src=${decision.source} cat=${decision.category} tx=$txId")
            } catch (e: Exception) {
                droppedPackets.incrementAndGet()
                Log.w(TAG, "Failed to deliver blocked DNS response for ${decision.normalizedDomain}", e)
            }
            return
        }

        // Forward all non-blocked domains (essential, allowlisted, unknown, policy-ineligible)
        allowCount.incrementAndGet()
        recordAllowed(decision.normalizedDomain)
        Log.d(TAG, "Allow/forward DNS domain=${decision.normalizedDomain} reason=${decision.reason} tx=$txId")

        // DNS response cache hit for forwarded queries (safe, short TTL)
        val qKey = DnsPacketUtils.parseDnsQuestionKey(dnsPayload, 12)
        if (qKey != null) {
            val cached = dnsCache[qKey]
            val now = System.currentTimeMillis()
            if (cached != null && cached.second > now) {
                try {
                    val resp = DnsPacketUtils.withTxId(cached.first, txId)
                    val pkt = DnsPacketUtils.buildIpv4UdpPacket(dstIp, srcIp, dstPort, srcPort, resp)
                    synchronized(output) { output.write(pkt); output.flush() }
                    deliveredResponses.incrementAndGet()
                    dnsCacheHits.incrementAndGet()
                    Log.d(TAG, "DNS cache hit domain=${decision.normalizedDomain} key=$qKey tx=$txId")
                    return
                } catch (e: Exception) {
                    dnsCache.remove(qKey)
                    Log.w(TAG, "DNS cache delivery failed, falling back to upstream", e)
                }
            } else if (cached != null) {
                dnsCache.remove(qKey)
            }
            dnsCacheMisses.incrementAndGet()
        }

        forwardUdpDnsQuery(dnsPayload, txId, srcIp, srcPort, dstIp, dstPort, gen)
    }

    private fun forwardUdpDnsQuery(
        dnsPayload: ByteArray,
        txId: Int,
        srcIp: String, srcPort: Int,
        dstIp: String, dstPort: Int,
        gen: Long
    ) {
        if (!shouldRunSession(gen)) return
        val cacheKey = DnsPacketUtils.parseDnsQuestionKey(dnsPayload, 12)
        val key = DnsPacketUtils.pendingKey(txId, srcPort)
        val req = PendingDnsRequest(key, txId, srcIp, srcPort, dstIp, dstPort, System.currentTimeMillis(), cacheKey)
        dnsCorrelation.register(req)
        // expire stale by exact key
        postDelayedOrDrop(PENDING_TTL_MS, "expire:$key") {
            dnsCorrelation.removeByKey(key)
        }
        val sock = upstreamUdpSocket
        if (sock == null) {
            upstreamFailures.incrementAndGet()
            dnsCorrelation.removeByKey(key)
            Log.e(TAG, "No upstream socket for DNS query tx=$txId")
            return
        }
        val upstreams = UPSTREAM_DNS
        if (upstreams.isEmpty()) {
            upstreamFailures.incrementAndGet()
            dnsCorrelation.removeByKey(key)
            Log.e(TAG, "No upstream DNS resolvers available tx=$txId")
            return
        }
        var sent = false
        var lastError: Exception? = null
        for (upstream in upstreams) {
            try {
                sock.send(DatagramPacket(dnsPayload, dnsPayload.size, upstream, DNS_PORT))
                forwardedQueries.incrementAndGet()
                Log.d(TAG, "Forwarded DNS tx=$txId key=$key to ${upstream.hostAddress}:$DNS_PORT")
                sent = true
                break
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Upstream send failed tx=$txId via ${upstream.hostAddress}", e)
            }
        }
        if (!sent) {
            // DNS forwarding failure: diagnostic only, NOT a successful block.
            upstreamFailures.incrementAndGet()
            dnsCorrelation.removeByKey(key)
            Log.w(TAG, "All upstream DNS forwards failed tx=$txId", lastError)
        }
    }

    private fun startDnsResponseReader(sock: DatagramSocket, output: FileOutputStream, gen: Long) {
        val reader = Thread({
            val buf = ByteArray(4096)
            Log.i(TAG, "DNS response reader started gen=$gen")
            try {
                while (shouldRunSession(gen)) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        if (!shouldRunSession(gen)) break
                        val resp = Arrays.copyOf(pkt.data, pkt.length)
                        if (resp.size < 12) {
                            Log.w(TAG, "Short upstream DNS response len=${resp.size}")
                            continue
                        }
                        val txId = DnsPacketUtils.readU16(resp, 0)
                        // Resolve by txId to complete stored pending request, remove exact full key
                        val req = dnsCorrelation.resolve(txId, System.currentTimeMillis(), PENDING_TTL_MS)
                        if (req == null) {
                            droppedPackets.incrementAndGet()
                            Log.d(TAG, "Unmatched/expired DNS response txId=$txId")
                            continue
                        }
                        // Cache successful upstream response for forwarded query (short TTL). Store template with txId=0.
                        try {
                            val flags = DnsPacketUtils.readU16(resp, 2)
                            val isResp = (flags and 0x8000) != 0
                            if (isResp && req.cacheKey != null) {
                                // evict if over cap (simple)
                                if (dnsCache.size >= dnsCacheMaxEntries) {
                                    val it = dnsCache.entries.iterator()
                                    if (it.hasNext()) { it.next(); it.remove() }
                                }
                                dnsCache[req.cacheKey] = Pair(DnsPacketUtils.withTxId(resp, 0), System.currentTimeMillis() + dnsCacheTtlMs)
                            }
                        } catch (_: Exception) { }
                        val ipPkt = DnsPacketUtils.buildIpv4UdpPacket(req.dstIp, req.srcIp, req.dstPort, req.srcPort, resp)
                        synchronized(output) { output.write(ipPkt); output.flush() }
                        deliveredResponses.incrementAndGet()
                        Log.d(TAG, "Delivered DNS response tx=$txId key=${req.key} to ${req.srcIp}:${req.srcPort}")
                    } catch (e: SocketException) {
                        if (shouldRunSession(gen)) Log.w(TAG, "Upstream DNS socket closed/error", e)
                        break
                    } catch (e: java.net.SocketTimeoutException) {
                        // periodic wakeup to recheck loop condition
                    } catch (e: IOException) {
                        upstreamFailures.incrementAndGet()
                        Log.w(TAG, "DNS response delivery error", e)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "DNS response reader fatal error", e)
                upstreamFailures.incrementAndGet()
            } finally {
                Log.i(TAG, "DNS response reader ended. gen=$gen current=${activeGeneration.get()}")
                if (gen == activeGeneration.get() && isRunning.get() && protectionEnabled.get()) {
                    requestStopFromWorker(gen, "dns-reader-ended")
                }
            }
        }, "AegisDroidDnsResponseReader").also { it.isDaemon = true }
        dnsResponseThread = reader
        reader.start()
    }

    /**
     * Best-effort TCP DNS handling for DNS-only TUN. Full TCP proxying is complex;
     * we drop safely to avoid breaking non-DNS traffic (which is not routed here).
     * UDP DNS (primary path) is fully handled.
     */
    private fun handleTcpDnsPacket(packet: ByteArray, length: Int, ihl: Int, srcIp: String, dstIp: String, output: FileOutputStream) {
        if (length < ihl + 20) { droppedPackets.incrementAndGet(); return }
        val dstPort = DnsPacketUtils.readU16(packet, ihl + 2)
        if (dstPort != DNS_PORT) { droppedPackets.incrementAndGet(); return }
        droppedPackets.incrementAndGet()
        tcpDnsDropped.incrementAndGet()
        Log.d(TAG, "Dropped TCP DNS packet to port 53 (DNS-only mode: UDP DNS handled; full TCP/53 proxy not safely supported)")
    }

    // --- Domain matching / accessors ---

    private fun getAllowlistMatchSet(): Set<String> {
        val base = allowlistDomainSet
        if (base.isNotEmpty()) return base
        val computed = HashSet<String>(allowlist.size)
        val it = allowlist.entries.iterator()
        while (it.hasNext()) computed.add(it.next().key)
        allowlistDomainSet = computed
        return computed
    }

    private fun isKnownDohResolver(ip: String): Boolean = dohResolvers.contains(ip)

    // --- Blocklist / Allowlist management ---

    internal fun getBlocklistInternal(): List<DomainEntry> = blocklist.values.toList()
    internal fun getAllowlistInternal(): List<DomainEntry> = allowlist.values.toList()

    internal fun removeFromBlocklistInternal(domain: String) {
        val d = DomainMatcher.normalize(domain) ?: domain.trim().lowercase()
        blocklist.remove(d); saveUserBlocklist()
    }
    internal fun removeFromAllowlistInternal(domain: String) {
        val d = DomainMatcher.normalize(domain) ?: domain.trim().lowercase()
        allowlist.remove(d); refreshAllowlistCaches(); saveUserAllowlist()
    }
    internal fun addToBlocklistInternal(domain: String) {
        val d = DomainMatcher.normalize(domain) ?: return
        // Do not allow adding essential domains to blocklist
        if (DnsFilterEngine.isEssentialDomain(d)) return
        blocklist[d] = DomainEntry(d, "user", "high", "User-added", "user"); saveUserBlocklist()
    }
    internal fun addToAllowlistInternal(domain: String) {
        val d = DomainMatcher.normalize(domain) ?: return
        allowlist[d] = DomainEntry(d, "user", "high", "User-added", "user"); refreshAllowlistCaches(); saveUserAllowlist()
    }

    private fun refreshAllowlistCaches() {
        val computed = HashSet<String>(allowlist.size)
        val it = allowlist.entries.iterator()
        while (it.hasNext()) computed.add(it.next().key)
        allowlistDomainSet = computed
        essentialExtraDomainSet = emptySet() // reserved for future explicit essential overrides
    }

    private fun loadBlocklist() {
        blocklist.clear()
        val jsonText = readCachedBlocklistJson() ?: readBackupBlocklistJson() ?: readAssetBlocklistJson()
        if (jsonText != null) {
            val fromCache = readCachedBlocklistJson() != null || readBackupBlocklistJson() != null
            val ok = applyBlocklistConfig(jsonText, sourceLabel = if (fromCache) "cache" else "asset", persistCache = false)
            if (!ok) {
                // fallback to asset if cache/backup application failed
                val asset = readAssetBlocklistJson()
                if (asset != null) applyBlocklistConfig(asset, sourceLabel = "asset-fallback", persistCache = false)
            }
        } else {
            Log.w(TAG, "No blocklist config available")
        }
        // reapply user-added blocklist entries
        val saved = prefs?.getString("adblock_user_blocklist", "") ?: ""
        if (saved.isNotEmpty()) saved.split(",").filter { it.isNotBlank() }.forEach {
            val d = DomainMatcher.normalize(it) ?: return@forEach
            if (!DnsFilterEngine.isEssentialDomain(d)) {
                blocklist[d] = DomainEntry(d, "user", "high", "User-added", "user")
            }
        }
    }

    private fun loadAllowlist() {
        allowlist.clear()
        val jsonText = readCachedBlocklistJson() ?: readBackupBlocklistJson() ?: readAssetBlocklistJson()
        var defaultsLoaded = false
        if (jsonText != null) {
            val parsed = BlocklistConfigParser.validateAndParse(jsonText, MAX_BLOCKLIST_BYTES)
            if (parsed.valid && parsed.parsed != null) {
                parsed.parsed.defaultAllowlist.forEach { d ->
                    allowlist[d] = DomainEntry(d, "system", "high", "Default allowlist (config)", "config")
                    defaultsLoaded = true
                }
                val us = parsed.parsed.updateSource.trim()
                if (us.startsWith("https://")) configuredUpdateSource = us
            }
        }
        if (!defaultsLoaded) {
            DnsFilterEngine.normalizeDomainSet(FALLBACK_ALLOWLIST).forEach {
                allowlist[it] = DomainEntry(it, "system", "high", "Default allowlist (fallback)", "fallback")
            }
        }
        // always ensure essential domains are allowlisted (defense-in-depth)
        DnsFilterEngine.ESSENTIAL_DOMAINS.forEach { d ->
            val n = DomainMatcher.normalize(d) ?: return@forEach
            if (!allowlist.containsKey(n)) {
                allowlist[n] = DomainEntry(n, "system", "high", "Essential domain protection", "essential")
            }
        }
        // reapply user-added allowlist entries
        val saved = prefs?.getString("adblock_user_allowlist", "") ?: ""
        if (saved.isNotEmpty()) saved.split(",").filter { it.isNotBlank() }.forEach {
            val d = DomainMatcher.normalize(it) ?: return@forEach
            allowlist[d] = DomainEntry(d, "user", "high", "User-added", "user")
        }
        refreshAllowlistCaches()
    }

    private fun readAssetBlocklistJson(): String? = try {
        assets.open("ad_domains.json").bufferedReader().use { it.readText() }
    } catch (e: Exception) { Log.w(TAG, "Failed to read ad_domains.json asset", e); null }

    private fun readCachedBlocklistJson(): String? = readValidatedConfigFile(File(filesDir, BLOCKLIST_CACHE_FILE))
    private fun readBackupBlocklistJson(): String? = readValidatedConfigFile(File(filesDir, BLOCKLIST_BACKUP_FILE))

    private fun readValidatedConfigFile(file: File): String? = try {
        if (!file.exists() || file.length() <= 0 || file.length() > MAX_BLOCKLIST_BYTES) null
        else {
            val text = file.readText(Charsets.UTF_8)
            val parsed = BlocklistConfigParser.validateAndParse(text, MAX_BLOCKLIST_BYTES)
            if (parsed.valid) text else null
        }
    } catch (_: Exception) { null }

    private fun applyBlocklistConfig(jsonText: String, sourceLabel: String, persistCache: Boolean): Boolean {
        val validation = BlocklistConfigParser.validateAndParse(jsonText, MAX_BLOCKLIST_BYTES)
        if (!validation.valid || validation.parsed == null) {
            lastParseDiagnostics = ParseDiagnostics()
            Log.w(TAG, "Invalid blocklist config ($sourceLabel): ${validation.error}")
            return false
        }
        val parsed = validation.parsed
        lastParseDiagnostics = parsed.diagnostics
        return try {
            blocklist.clear()
            // load domains (deduped/normalized by parser)
            parsed.domains.forEach { (domain, entry) ->
                // Essential domains must never be blocked even if present in source
                if (!DnsFilterEngine.isEssentialDomain(domain)) {
                    blocklist[domain] = entry.copy(source = entry.source.ifBlank { sourceLabel })
                }
            }
            // DoH resolvers
            dohResolvers = if (parsed.dohResolvers.isNotEmpty()) parsed.dohResolvers.toSet() else FALLBACK_DOH_RESOLVERS
            // update source
            val us = parsed.updateSource.trim()
            if (us.startsWith("https://")) configuredUpdateSource = us
            if (persistCache) {
                persistCacheWithRollback(jsonText)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to apply blocklist config ($sourceLabel)", e)
            false
        }
    }

    private fun persistCacheWithRollback(jsonText: String): Boolean {
        val cache = File(filesDir, BLOCKLIST_CACHE_FILE)
        val backup = File(filesDir, BLOCKLIST_BACKUP_FILE)
        val tmp = File(filesDir, BLOCKLIST_TMP_FILE)
        return try {
            // write temp first
            FileOutputStream(tmp).use { it.write(jsonText.toByteArray(Charsets.UTF_8)); it.fd.sync() }
            // backup current known-good cache if valid
            if (cache.exists()) {
                val current = try { cache.readText(Charsets.UTF_8) } catch (_: Exception) { null }
                if (current != null && BlocklistConfigParser.validateAndParse(current, MAX_BLOCKLIST_BYTES).valid) {
                    try {
                        FileOutputStream(backup).use { it.write(current.toByteArray(Charsets.UTF_8)); it.fd.sync() }
                    } catch (_: Exception) {}
                }
            }
            val renamed = tmp.renameTo(cache) || (cache.delete() && tmp.renameTo(cache))
            if (!renamed) {
                // fallback copy
                cache.writeText(jsonText, Charsets.UTF_8)
                try { tmp.delete() } catch (_: Exception) {}
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist blocklist cache", e)
            try { tmp.delete() } catch (_: Exception) {}
            false
        }
    }

    private fun rollbackToPreviousConfig(reason: String): Boolean {
        Log.w(TAG, "Rolling back blocklist config: $reason")
        val backup = readBackupBlocklistJson()
        val asset = readAssetBlocklistJson()
        val candidate = backup ?: asset ?: return false
        val label = if (backup != null) "backup-rollback" else "asset-rollback"
        val ok = applyBlocklistConfig(candidate, label, persistCache = false)
        if (ok && backup != null) {
            // restore backup as active cache best-effort
            try { persistCacheWithRollback(candidate) } catch (_: Exception) {}
        }
        return ok
    }

    private fun refreshBlocklistFromTrustedSourceIfConfigured(force: Boolean) {
        val source = getConfiguredUpdateSourceInternal().trim()
        if (!source.startsWith("https://")) {
            recordUpdateStatus("skipped-no-trusted-source", if (source.isBlank()) "not-configured" else "invalid-source", appendHistory = force)
            return
        }
        if (!updateEnabled.get()) {
            recordUpdateStatus("skipped-disabled", "updates-disabled", appendHistory = force)
            return
        }
        val last = prefs?.getLong(PREFS_BLOCKLIST_LAST_UPDATE, 0L) ?: 0L
        if (!force && System.currentTimeMillis() - last < UPDATE_MIN_INTERVAL_MS) {
            recordUpdateStatus("skipped-interval", "", appendHistory = false)
            return
        }
        appendUpdateHistory("attempt source=$source force=$force")
        try {
            val conn = (URL(source).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000; readTimeout = 7000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                instanceFollowRedirects = false // prevent redirect-based SSRF/trust changes
                useCaches = false
            }
            try {
                val code = conn.responseCode
                if (code != 200) {
                    recordUpdateStatus("failed-http-$code", "http-$code", appendHistory = true)
                    Log.w(TAG, "Trusted blocklist refresh failed: HTTP $code; keeping previous config")
                    return
                }
                val contentLength = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    conn.contentLengthLong
                } else {
                    conn.contentLength.toLong()
                }
                if (contentLength > MAX_BLOCKLIST_BYTES.toLong()) {
                    recordUpdateStatus("failed-too-large", "content-length", appendHistory = true)
                    Log.w(TAG, "Trusted blocklist refresh rejected: content too large")
                    return
                }
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (text.toByteArray(Charsets.UTF_8).size > MAX_BLOCKLIST_BYTES) {
                    recordUpdateStatus("failed-too-large", "body-size", appendHistory = true)
                    return
                }
                val validation = BlocklistConfigParser.validateAndParse(text, MAX_BLOCKLIST_BYTES)
                if (!validation.valid || validation.parsed == null) {
                    recordUpdateStatus("failed-validation", validation.error ?: "invalid", appendHistory = true)
                    Log.w(TAG, "Trusted blocklist refresh rejected: invalid config ${validation.error}")
                    return
                }
                // Apply only after validation; keep previous state on failure
                val applied = applyBlocklistConfig(text, sourceLabel = "trusted-cache", persistCache = true)
                if (!applied) {
                    recordUpdateStatus("failed-apply", "apply-error", appendHistory = true)
                    rollbackToPreviousConfig("apply-failed-after-download")
                    return
                }
                prefs?.edit()?.putLong(PREFS_BLOCKLIST_LAST_UPDATE, System.currentTimeMillis())?.apply()
                // Reload allowlist/user entries to stay consistent with config changes
                loadAllowlist()
                val savedBlock = prefs?.getString("adblock_user_blocklist", "") ?: ""
                if (savedBlock.isNotEmpty()) savedBlock.split(",").filter { it.isNotBlank() }.forEach {
                    val d = DomainMatcher.normalize(it) ?: return@forEach
                    if (!DnsFilterEngine.isEssentialDomain(d)) {
                        blocklist[d] = DomainEntry(d, "user", "high", "User-added", "user")
                    }
                }
                val d = lastParseDiagnostics
                recordUpdateStatus("success", "", appendHistory = true, extra = "domains=${blocklist.size} dup=${d.duplicateEntries} conflict=${d.conflictEntries}")
                Log.i(TAG, "Blocklist refreshed from trusted source")
            } finally { try { conn.disconnect() } catch (_: Exception) {} }
        } catch (e: Exception) {
            recordUpdateStatus("failed-exception", e.javaClass.simpleName, appendHistory = true)
            Log.w(TAG, "Trusted blocklist refresh failed; keeping bundled/cached fallback", e)
        }
    }

    private fun recordUpdateStatus(status: String, error: String, appendHistory: Boolean = false, extra: String = "") {
        lastUpdateStatus.set(status)
        lastUpdateError.set(error)
        prefs?.edit()?.apply {
            putString(PREFS_BLOCKLIST_LAST_STATUS, status)
            putString(PREFS_BLOCKLIST_LAST_ERROR, error)
            apply()
        }
        if (appendHistory) {
            val suffix = buildString {
                if (error.isNotBlank()) append(" err=$error")
                if (extra.isNotBlank()) append(" $extra")
            }
            appendUpdateHistory("$status$suffix")
        }
    }

    private fun saveUserBlocklist() {
        val user = blocklist.values.filter { it.source == "user" }.joinToString(",") { it.domain }
        prefs?.edit()?.putString("adblock_user_blocklist", user)?.apply()
    }
    private fun saveUserAllowlist() {
        val user = allowlist.values.filter { it.source == "user" }.joinToString(",") { it.domain }
        prefs?.edit()?.putString("adblock_user_allowlist", user)?.apply()
    }

    // --- Stats/logs/state ---

    private fun recordBlocked(domain: String, source: String? = null, category: String? = null) {
        val label = when {
            !source.isNullOrBlank() && !category.isNullOrBlank() -> "$domain [$source/$category]"
            !source.isNullOrBlank() -> "$domain [$source]"
            else -> domain
        }
        blockedDomains.add(label)
        while (blockedDomains.size > maxRecentEntries) blockedDomains.poll()
        savePrefs()
    }
    private fun recordAllowed(domain: String) {
        allowedDomains.add(domain)
        while (allowedDomains.size > maxRecentEntries) allowedDomains.poll()
    }

    private fun clearLogsInternal() {
        blockedDomains.clear(); allowedDomains.clear()
        blockCount.set(0); allowCount.set(0); dohBlockedCount.set(0)
        forwardedQueries.set(0); deliveredResponses.set(0); droppedPackets.set(0); upstreamFailures.set(0)
        invalidQueries.set(0); tcpDnsDropped.set(0); dnsCacheHits.set(0); dnsCacheMisses.set(0)
        dnsCache.clear()
        savePrefs()
    }

    internal fun getUpdateHistoryInternal(): List<String> = ArrayList(updateHistory)
    internal fun getConfiguredUpdateSourceInternal(): String {
        val src = prefs?.getString(PREFS_BLOCKLIST_UPDATE_SOURCE, "")?.trim().orEmpty().ifBlank { configuredUpdateSource }
        return src
    }
    internal fun isUpdateEnabledInternal(): Boolean = updateEnabled.get() && getConfiguredUpdateSourceInternal().startsWith("https://")

    internal fun setTrustedUpdateSourceInternal(url: String?, enabled: Boolean) {
        val cleaned = url?.trim().orEmpty()
        val valid = cleaned.startsWith("https://")
        val finalUrl = if (valid) cleaned else ""
        configuredUpdateSource = finalUrl
        updateEnabled.set(enabled && finalUrl.isNotEmpty())
        prefs?.edit()?.apply {
            putString(PREFS_BLOCKLIST_UPDATE_SOURCE, finalUrl)
            putBoolean(PREFS_BLOCKLIST_UPDATE_ENABLED, updateEnabled.get())
            apply()
        }
        if (finalUrl.isEmpty()) {
            recordUpdateStatus("disabled-or-cleared", if (!enabled) "disabled" else "invalid-or-empty-source")
        } else {
            recordUpdateStatus(if (updateEnabled.get()) "configured" else "configured-disabled", "")
        }
    }

    internal fun triggerBlocklistRefreshInternal(force: Boolean) {
        postOrRun({ refreshBlocklistFromTrustedSourceIfConfigured(force = force) }, "refreshBlocklist:${if (force) "force" else "auto"}")
    }

    internal fun rollbackBlocklistInternal(): Boolean {
        val ok = rollbackToPreviousConfig("user-requested")
        if (ok) {
            loadAllowlist()
            val savedBlock = prefs?.getString("adblock_user_blocklist", "") ?: ""
            if (savedBlock.isNotEmpty()) savedBlock.split(",").filter { it.isNotBlank() }.forEach {
                val d = DomainMatcher.normalize(it) ?: return@forEach
                if (!DnsFilterEngine.isEssentialDomain(d)) {
                    blocklist[d] = DomainEntry(d, "user", "high", "User-added", "user")
                }
            }
            recordUpdateStatus("rollback-applied", "", appendHistory = true, extra = "domains=${blocklist.size}")
        } else {
            recordUpdateStatus("rollback-failed", "no-backup-or-asset", appendHistory = true)
        }
        return ok
    }

    internal fun getBlocklistStatusSummaryInternal(): String {
        val sourceCounts = HashMap<String, Int>()
        blocklist.values.forEach { e -> sourceCounts[e.source] = (sourceCounts[e.source] ?: 0) + 1 }
        val srcSummary = if (sourceCounts.isEmpty()) "none" else sourceCounts.entries.sortedBy { it.key }.joinToString(", ") { "${it.key}:${it.value}" }
        val d = lastParseDiagnostics
        return "domains=${blocklist.size} allowlist=${allowlist.size} sources={$srcSummary} parse(total=${d.totalEntries},accepted=${d.acceptedEntries},duplicates=${d.duplicateEntries},conflicts=${d.conflictEntries},invalid=${d.invalidEntries}) update=${lastUpdateStatus.get()} err=${lastUpdateError.get()} enabled=${isUpdateEnabledInternal()} configured=${getConfiguredUpdateSourceInternal().ifBlank { "(none)" }}"
    }

    internal fun getBlockCount(): Long = blockCount.get()
    internal fun getAllowCount(): Long = allowCount.get()
    internal fun getDohBlockedCount(): Long = dohBlockedCount.get()
    internal fun getRecentBlockedInternal(): List<String> = ArrayList(blockedDomains)
    internal fun getRecentAllowedInternal(): List<String> = ArrayList(allowedDomains)
    internal fun getDiagnosticsSnapshotInternal(): String {
        val d = lastParseDiagnostics
        return "blocked=${blockCount.get()} allowed=${allowCount.get()} forwarded=${forwardedQueries.get()} delivered=${deliveredResponses.get()} dropped=${droppedPackets.get()} upstreamFailures=${upstreamFailures.get()} invalid=${invalidQueries.get()} dohBlocked=${dohBlockedCount.get()} tcpDnsDropped=${tcpDnsDropped.get()} cacheHits=${dnsCacheHits.get()} cacheMisses=${dnsCacheMisses.get()} cacheSize=${dnsCache.size} profile=$filterProfile domains=${blocklist.size} sourcesConfigured=${getConfiguredUpdateSourceInternal().isNotBlank()} updateEnabled=${isUpdateEnabledInternal()} updateStatus=${lastUpdateStatus.get()} updateError=${lastUpdateError.get()} parseDup=${d.duplicateEntries} parseConflict=${d.conflictEntries} parseInvalid=${d.invalidEntries}"
    }
    internal fun isProtectionEnabled(): Boolean = protectionEnabled.get()
    internal fun isVpnRunning(): Boolean = isRunning.get()
    internal fun isBlockDohEnabled(): Boolean = blockDoH.get()

    private fun loadState() {
        protectionEnabled.set(prefs?.getBoolean(PREFS_PROTECTION_ENABLED, false) ?: false)
        blockCount.set(prefs?.getLong(PREFS_BLOCK_COUNT, 0) ?: 0)
        allowCount.set(prefs?.getLong(PREFS_ALLOW_COUNT, 0) ?: 0)
        blockDoH.set(prefs?.getBoolean(PREFS_BLOCK_DOH, false) ?: false)
        filterProfile = prefs?.getString(PREFS_FILTER_PROFILE, "balanced") ?: "balanced"
        lastUpdateStatus.set(prefs?.getString(PREFS_BLOCKLIST_LAST_STATUS, "not-attempted") ?: "not-attempted")
        lastUpdateError.set(prefs?.getString(PREFS_BLOCKLIST_LAST_ERROR, "") ?: "")
        // Preserve prior behavior: updates enabled by default; explicit pref can disable
        updateEnabled.set(prefs?.getBoolean(PREFS_BLOCKLIST_UPDATE_ENABLED, true) ?: true)
        updateHistory.clear()
        val hist = prefs?.getString(PREFS_BLOCKLIST_UPDATE_HISTORY, "") ?: ""
        if (hist.isNotBlank()) {
            hist.split("\n").filter { it.isNotBlank() }.takeLast(MAX_UPDATE_HISTORY).forEach { updateHistory.add(it) }
        }
    }

    internal fun setFilterProfileInternal(profile: String) {
        val p = when (profile.lowercase()) {
            "aggressive", "privacy", "custom" -> profile.lowercase()
            else -> "balanced"
        }
        filterProfile = p
        prefs?.edit()?.putString(PREFS_FILTER_PROFILE, p)?.apply()
    }

    private fun profileAllowedCategories(): Set<String> = when (filterProfile) {
        "privacy" -> setOf("tracking", "tracker", "analytics", "attribution", "telemetry", "metrics", "advertising", "ads", "ad")
        "aggressive" -> DnsFilterEngine.DEFAULT_BLOCK_CATEGORIES
        "custom" -> DnsFilterEngine.DEFAULT_BLOCK_CATEGORIES
        else -> DnsFilterEngine.DEFAULT_BLOCK_CATEGORIES // balanced = current behavior
    }

    private fun savePrefs() {
        prefs?.edit()?.apply {
            putBoolean(PREFS_PROTECTION_ENABLED, protectionEnabled.get())
            putLong(PREFS_BLOCK_COUNT, blockCount.get())
            putLong(PREFS_ALLOW_COUNT, allowCount.get())
            putBoolean(PREFS_BLOCK_DOH, blockDoH.get())
            putBoolean(PREFS_BLOCKLIST_UPDATE_ENABLED, updateEnabled.get())
            apply()
        }
    }

    private fun appendUpdateHistory(entry: String) {
        val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val line = "$ts | $entry"
        updateHistory.add(line)
        while (updateHistory.size > MAX_UPDATE_HISTORY) updateHistory.poll()
        try {
            prefs?.edit()?.putString(PREFS_BLOCKLIST_UPDATE_HISTORY, updateHistory.joinToString("\n"))?.apply()
        } catch (_: Exception) {}
    }



    private fun startForegroundService() {
        try {
            val channelId = NOTIFICATION_CHANNEL_ID
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(channelId, "AegisDroid VPN Service", NotificationManager.IMPORTANCE_LOW)
                channel.description = "AegisDroid DNS filtering VPN"
                (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
            }
            @Suppress("DEPRECATION")
            val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, channelId)
                    .setContentTitle("AegisDroid Privacy Protection")
                    .setContentText("DNS filtering active (VPN on)")
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setOngoing(true).build()
            } else {
                Notification.Builder(this)
                    .setContentTitle("AegisDroid Privacy Protection")
                    .setContentText("DNS filtering active (VPN on)")
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setOngoing(true).build()
            }
            startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start foreground service", e)
        }
    }
}
