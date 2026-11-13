package org.aegisdroid.app.adblock

/**
 * Production DNS filtering and blocklist policy logic.
 * Pure/JVM-testable (no Android framework dependencies).
 */

data class DomainEntry(
    val domain: String,
    val category: String,
    val confidence: String,
    val description: String,
    val source: String
)

data class AppUidStats(
    val uid: Int,
    var blockedCount: Long = 0,
    var allowedCount: Long = 0,
    var lastSeen: Long = 0
)

enum class FilterDecisionKind {
    ALLOW_ESSENTIAL,
    ALLOW_ALLOWLIST,
    BLOCK,
    FORWARD_UNKNOWN
}

data class FilterDecision(
    val kind: FilterDecisionKind,
    val normalizedDomain: String,
    val matchedDomain: String? = null,
    val category: String? = null,
    val confidence: String? = null,
    val source: String? = null,
    val reason: String = ""
) {
    val shouldBlock: Boolean get() = kind == FilterDecisionKind.BLOCK
    val shouldForward: Boolean get() = !shouldBlock
}

object DomainMatcher {
    fun normalize(raw: String?): String? {
        if (raw == null) return null
        val d = raw.trim().lowercase().trimEnd('.')
        if (d.isEmpty() || d.length > 253) return null
        if (d == "localhost") return d
        // Conservative DNS label/domain charset
        if (!Regex("^[a-z0-9._-]+$").matches(d)) return null
        if (!d.contains('.')) return null
        val labels = d.split('.')
        if (labels.any { label ->
                label.isEmpty() || label.length > 63 ||
                    label.startsWith('-') || label.endsWith('-')
            }) return null
        return d
    }

    /** Exact or suffix (subdomain) match against a normalized domain set. */
    fun matchesDomainOrSubdomain(normalizedDomain: String, domainSet: Set<String>): String? {
        if (domainSet.contains(normalizedDomain)) return normalizedDomain
        val parts = normalizedDomain.split('.')
        for (i in 1 until parts.size) {
            val suffix = parts.subList(i, parts.size).joinToString(".")
            if (domainSet.contains(suffix)) return suffix
        }
        return null
    }

    fun matchesDomainOrSubdomain(normalizedDomain: String, domainMap: Map<String, DomainEntry>): String? =
        matchesDomainOrSubdomain(normalizedDomain, domainMap.keys)
}

data class BlocklistMetadata(
    val schemaVersion: Int = 0,
    val description: String = "",
    val generated: String = "",
    val updateSource: String = "",
    val sourceNames: List<String> = emptyList()
)

data class DomainConflict(
    val domain: String,
    val keptSource: String,
    val incomingSource: String,
    val keptCategory: String,
    val incomingCategory: String,
    val type: String // "duplicate" or "conflict"
)

data class ParseDiagnostics(
    val totalEntries: Int = 0,
    val acceptedEntries: Int = 0,
    val duplicateEntries: Int = 0,
    val conflictEntries: Int = 0,
    val invalidEntries: Int = 0,
    val conflicts: List<DomainConflict> = emptyList()
)

data class ParsedBlocklistConfig(
    val metadata: BlocklistMetadata,
    val defaultAllowlist: Set<String>,
    val dohResolvers: Set<String>,
    val domains: Map<String, DomainEntry>,
    val updateSource: String,
    val diagnostics: ParseDiagnostics = ParseDiagnostics()
)

object DnsFilterEngine {
    /**
     * Essential/system/service domains that must remain reachable.
     * Conservative baseline; explicit allowlist precedence still applies.
     */
    val ESSENTIAL_DOMAINS: Set<String> = setOf(
        // YouTube / Google core (compatibility)
        "youtube.com", "googlevideo.com", "ytimg.com", "youtu.be",
        "google.com", "gstatic.com", "googleapis.com", "android.com",
        "googleusercontent.com",
        // Platform / updates / identity / productivity basics
        "microsoft.com", "windowsupdate.com", "live.com", "office.com", "msn.com",
        "apple.com", "icloud.com",
        // Messaging / essential services
        "whatsapp.com", "whatsapp.net",
        "github.com", "githubusercontent.com",
        "f-droid.org",
        "wikipedia.org", "wikimedia.org",
        // Common CDNs/infrastructure often required for app/content delivery (conservative connectivity protection)
        "akamaihd.net", "akamaized.net", "cloudfront.net", "fastly.net"
    )

    /**
     * Categories treated as verified ad/tracker blocking targets for DNS filtering.
     * Includes AegisDroid curated categories and common external-source categories.
     */
    val DEFAULT_BLOCK_CATEGORIES: Set<String> = setOf(
        "advertising", "ads", "ad", "tracking", "tracker", "analytics", "attribution", "telemetry", "metrics"
    )

    fun isEssentialDomain(normalizedDomain: String, extraEssential: Set<String> = emptySet()): Boolean {
        return DomainMatcher.matchesDomainOrSubdomain(normalizedDomain, ESSENTIAL_DOMAINS) != null ||
            (extraEssential.isNotEmpty() && DomainMatcher.matchesDomainOrSubdomain(normalizedDomain, extraEssential) != null)
    }

    /**
     * Decide whether a domain should be blocked or forwarded.
     *
     * Priority:
     * 1. Essential domain protection (allow/forward)
     * 2. Allowlist precedence (allow/forward)
     * 3. Blocklist match for eligible verified ad/tracker categories/confidence (block)
     * 4. Unknown/unmatched domains allowed by default (forward)
     *
     * DNS failures are not represented here and must never be counted as successful blocking by callers.
     */
    fun decide(
        rawDomain: String,
        allowlistDomains: Set<String>,
        blocklistEntries: Map<String, DomainEntry>,
        essentialExtra: Set<String> = emptySet(),
        allowedBlockCategories: Set<String> = DEFAULT_BLOCK_CATEGORIES,
        requireKnownCategoryForBlock: Boolean = false,
        minimumConfidenceRank: Int = 0
    ): FilterDecision {
        val domain = DomainMatcher.normalize(rawDomain)
            ?: return FilterDecision(FilterDecisionKind.FORWARD_UNKNOWN, rawDomain.trim().lowercase(), reason = "invalid-domain-forward")

        // 1) Essential protection
        val essentialMatch = DomainMatcher.matchesDomainOrSubdomain(domain, ESSENTIAL_DOMAINS)
            ?: if (essentialExtra.isNotEmpty()) DomainMatcher.matchesDomainOrSubdomain(domain, essentialExtra) else null
        if (essentialMatch != null) {
            return FilterDecision(FilterDecisionKind.ALLOW_ESSENTIAL, domain, matchedDomain = essentialMatch, reason = "essential-domain")
        }

        // 2) Allowlist precedence (exact + subdomain)
        val allowMatch = DomainMatcher.matchesDomainOrSubdomain(domain, allowlistDomains)
        if (allowMatch != null) {
            return FilterDecision(FilterDecisionKind.ALLOW_ALLOWLIST, domain, matchedDomain = allowMatch, reason = "allowlist-precedence")
        }

        // 3) Blocklist match (exact + subdomain) with conservative policy
        val blockMatchDomain = DomainMatcher.matchesDomainOrSubdomain(domain, blocklistEntries.keys)
        if (blockMatchDomain != null) {
            val entry = blocklistEntries[blockMatchDomain]
            val category = entry?.category?.lowercase()?.trim().orEmpty().ifBlank { "unknown" }
            val confidence = entry?.confidence?.lowercase()?.trim().orEmpty().ifBlank { "unknown" }
            val categoryOk = if (requireKnownCategoryForBlock) allowedBlockCategories.contains(category) else true
            val confidenceOk = confidenceRank(confidence) >= minimumConfidenceRank || confidence == "unknown"
            if (categoryOk && confidenceOk) {
                return FilterDecision(
                    FilterDecisionKind.BLOCK,
                    domain,
                    matchedDomain = blockMatchDomain,
                    category = category,
                    confidence = confidence,
                    source = entry?.source,
                    reason = "verified-blocklist-match"
                )
            }
            // Matched but not eligible by policy -> forward safely (connectivity-first)
            return FilterDecision(
                FilterDecisionKind.FORWARD_UNKNOWN,
                domain,
                matchedDomain = blockMatchDomain,
                category = category,
                confidence = confidence,
                source = entry?.source,
                reason = "policy-ineligible-forward"
            )
        }

        // 4) Unknown domains allowed by default
        return FilterDecision(FilterDecisionKind.FORWARD_UNKNOWN, domain, reason = "unknown-allowed-default")
    }

    fun confidenceRank(c: String): Int = when (c.lowercase()) {
        "high" -> 3
        "medium" -> 2
        "low" -> 1
        else -> 0
    }

    fun normalizeDomainSet(values: Collection<String>): Set<String> =
        values.mapNotNull { DomainMatcher.normalize(it) }.toSet()
}

object BlocklistConfigParser {

    data class ValidationResult(
        val valid: Boolean,
        val error: String? = null,
        val parsed: ParsedBlocklistConfig? = null
    )

    fun validateAndParse(jsonText: String, maxBytes: Int = 2 * 1024 * 1024): ValidationResult {
        return try {
            if (jsonText.toByteArray(Charsets.UTF_8).size > maxBytes) {
                return ValidationResult(false, "config-too-large")
            }
            val data = org.json.JSONObject(jsonText)
            val domainsArr = data.optJSONArray("domains") ?: return ValidationResult(false, "missing-domains")
            val domains = linkedMapOf<String, DomainEntry>()
            val seen = HashSet<String>()
            val conflicts = ArrayList<DomainConflict>()
            var duplicateEntries = 0
            var conflictEntries = 0
            var invalidEntries = 0
            var totalEntries = 0
            for (i in 0 until domainsArr.length()) {
                val item = domainsArr.optJSONObject(i)
                if (item == null) { invalidEntries++; continue }
                totalEntries++
                val raw = item.optString("domain", "")
                val domain = DomainMatcher.normalize(raw)
                if (domain == null) { invalidEntries++; continue }
                val category = item.optString("category", "unknown").trim().ifBlank { "unknown" }.lowercase()
                val confidence = item.optString("confidence", "medium").trim().ifBlank { "medium" }.lowercase()
                val source = item.optString("source", "config").trim().ifBlank { "config" }
                val incoming = DomainEntry(
                    domain = domain,
                    category = category,
                    confidence = confidence,
                    description = item.optString("description", ""),
                    source = source
                )
                if (!seen.add(domain)) {
                    duplicateEntries++
                    val kept = domains[domain]
                    val isConflict = kept != null && (kept.category != incoming.category || kept.confidence != incoming.confidence || kept.source != incoming.source)
                    if (isConflict) conflictEntries++
                    if (conflicts.size < 200) {
                        conflicts.add(DomainConflict(
                            domain = domain,
                            keptSource = kept?.source ?: "",
                            incomingSource = incoming.source,
                            keptCategory = kept?.category ?: "",
                            incomingCategory = incoming.category,
                            type = if (isConflict) "conflict" else "duplicate"
                        ))
                    }
                    continue // dedup: keep first occurrence
                }
                domains[domain] = incoming
            }
            val defaultAllow = linkedSetOf<String>()
            val allowArr = data.optJSONArray("default_allowlist")
            if (allowArr != null) {
                for (i in 0 until allowArr.length()) {
                    val d = DomainMatcher.normalize(allowArr.optString(i, "")) ?: continue
                    defaultAllow.add(d)
                }
            }
            val dohResolvers = linkedSetOf<String>()
            val dohArr = data.optJSONArray("doh_resolvers")
            if (dohArr != null) {
                for (i in 0 until dohArr.length()) {
                    val ip = dohArr.optString(i, "").trim()
                    if (isValidIpv4(ip)) dohResolvers.add(ip)
                }
            }
            val updateSource = data.optString("update_source", "").trim()
            val sourceNames = mutableListOf<String>()
            val sourcesArr = data.optJSONArray("sources")
            if (sourcesArr != null) {
                for (i in 0 until sourcesArr.length()) {
                    val s = sourcesArr.optJSONObject(i) ?: continue
                    val name = s.optString("name", "").trim()
                    if (name.isNotEmpty()) sourceNames.add(name)
                }
            }
            val meta = BlocklistMetadata(
                schemaVersion = data.optInt("schema_version", 0),
                description = data.optString("description", ""),
                generated = data.optString("generated", ""),
                updateSource = updateSource,
                sourceNames = sourceNames
            )
            val diagnostics = ParseDiagnostics(
                totalEntries = totalEntries,
                acceptedEntries = domains.size,
                duplicateEntries = duplicateEntries,
                conflictEntries = conflictEntries,
                invalidEntries = invalidEntries,
                conflicts = conflicts
            )
            val parsed = ParsedBlocklistConfig(meta, defaultAllow, dohResolvers, domains, updateSource, diagnostics)
            ValidationResult(true, null, parsed)
        } catch (e: Exception) {
            ValidationResult(false, "invalid-json:${e.javaClass.simpleName}")
        }
    }

    fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }
}
