package org.aegisdroid.app.adblock

import org.junit.Assert.*
import org.junit.Test

class DnsFilteringEngineTest {

    private fun entry(domain: String, category: String = "advertising", confidence: String = "high", source: String = "test"): DomainEntry =
        DomainEntry(domain, category, confidence, "$domain entry", source)

    @Test
    fun `normalize handles case whitespace and trailing dot`() {
        assertEquals("example.com", DomainMatcher.normalize(" Example.COM. "))
        assertEquals("sub.example.co.uk", DomainMatcher.normalize("sub.example.co.uk."))
        assertNull(DomainMatcher.normalize(""))
        assertNull(DomainMatcher.normalize("notadomain"))
        assertNull(DomainMatcher.normalize("-bad-.com"))
    }

    @Test
    fun `domain and subdomain matching works`() {
        val set = setOf("doubleclick.net", "ads.example.org")
        assertEquals("doubleclick.net", DomainMatcher.matchesDomainOrSubdomain("doubleclick.net", set))
        assertEquals("doubleclick.net", DomainMatcher.matchesDomainOrSubdomain("ad.doubleclick.net", set))
        assertEquals("doubleclick.net", DomainMatcher.matchesDomainOrSubdomain("a.b.doubleclick.net", set))
        assertEquals("ads.example.org", DomainMatcher.matchesDomainOrSubdomain("x.ads.example.org", set))
        assertNull(DomainMatcher.matchesDomainOrSubdomain("example.net", set))
        assertNull(DomainMatcher.matchesDomainOrSubdomain("notdoubleclick.net", set))
    }

    @Test
    fun `allowlist precedence over blocklist and essential protection`() {
        val allow = setOf("doubleclick.net", "safe.example.com")
        val block = mapOf(
            "doubleclick.net" to entry("doubleclick.net"),
            "tracker.example.com" to entry("tracker.example.com", category = "tracking"),
            "ads.safe.example.com" to entry("ads.safe.example.com")
        )
        // allowlist wins even if in blocklist
        val d1 = DnsFilterEngine.decide("ad.doubleclick.net", allow, block)
        assertEquals(FilterDecisionKind.ALLOW_ALLOWLIST, d1.kind)
        assertTrue(d1.shouldForward)
        // essential wins
        val d2 = DnsFilterEngine.decide("www.youtube.com", emptySet(), mapOf("youtube.com" to entry("youtube.com")))
        assertEquals(FilterDecisionKind.ALLOW_ESSENTIAL, d2.kind)
        assertEquals("youtube.com", d2.matchedDomain)
        // normal block
        val d3 = DnsFilterEngine.decide("x.tracker.example.com", allow, block)
        assertEquals(FilterDecisionKind.BLOCK, d3.kind)
        assertEquals("tracker.example.com", d3.matchedDomain)
        assertEquals("tracking", d3.category)
    }

    @Test
    fun `unknown domains are allowed by default`() {
        val allow = setOf("allowed.example")
        val block = mapOf("ads.example" to entry("ads.example"))
        val d = DnsFilterEngine.decide("totally-unknown.example.org", allow, block)
        assertEquals(FilterDecisionKind.FORWARD_UNKNOWN, d.kind)
        assertTrue(d.shouldForward)
        assertFalse(d.shouldBlock)
    }

    @Test
    fun `essential domains protected including common and popular app services`() {
        val block = mapOf(
            "whatsapp.net" to entry("whatsapp.net"),
            "googleapis.com" to entry("googleapis.com"),
            "github.com" to entry("github.com"),
            "youtube.com" to entry("youtube.com"),
            "apple.com" to entry("apple.com"),
            "microsoft.com" to entry("microsoft.com"),
            "gstatic.com" to entry("gstatic.com"),
            "icloud.com" to entry("icloud.com"),
            "google.com" to entry("google.com")
        )
        val essentials = listOf(
            "www.youtube.com", "googlevideo.com", "i.ytimg.com",
            "api.whatsapp.net", "web.whatsapp.com",
            "maps.googleapis.com", "fonts.googleapis.com", "play.googleapis.com",
            "raw.githubusercontent.com", "github.com",
            "play.google.com", "accounts.google.com",
            "update.microsoft.com", "login.microsoftonline.com", "office.com",
            "www.apple.com", "icloud.com", "api.apple-cloudkit.com".let { "api.icloud.com" },
            "connectivitycheck.gstatic.com", "www.gstatic.com"
        )
        for (domain in essentials) {
            val d = DnsFilterEngine.decide(domain, emptySet(), block)
            assertTrue("expected essential/allow for $domain but got ${d.kind}/${d.reason}", d.shouldForward)
            assertTrue("must not block essential $domain", !d.shouldBlock)
        }
    }

    @Test
    fun `category and policy can gate blocking but defaults allow verified curated categories`() {
        val block = mapOf(
            "ads.example" to entry("ads.example", category = "advertising", confidence = "high"),
            "track.example" to entry("track.example", category = "analytics", confidence = "medium"),
            "weird.example" to entry("weird.example", category = "unknown", confidence = "low")
        )
        assertTrue(DnsFilterEngine.decide("ads.example", emptySet(), block).shouldBlock)
        assertTrue(DnsFilterEngine.decide("x.track.example", emptySet(), block).shouldBlock)
        // require known category -> unknown category forwarded safely
        val d = DnsFilterEngine.decide("weird.example", emptySet(), block, requireKnownCategoryForBlock = true)
        assertTrue(d.shouldForward)
        assertEquals(FilterDecisionKind.FORWARD_UNKNOWN, d.kind)
        assertEquals("policy-ineligible-forward", d.reason)
    }

    @Test
    fun `parser validates dedups normalizes and reports duplicates or conflicts`() {
        val json = """
            {
              "schema_version": 3,
              "description": "test",
              "update_source": "https://example.com/list.json",
              "sources": [{"name":"A","url":"https://a"}],
              "default_allowlist": ["YouTube.com.", " google.com ", "bad domain"],
              "doh_resolvers": ["1.1.1.1", "999.1.1.1", "8.8.8.8"],
              "domains": [
                {"domain":"DoubleClick.net","category":"Advertising","confidence":"High","description":"d","source":"s1"},
                {"domain":"doubleclick.net","category":"tracking","confidence":"medium","description":"dup","source":"s2"},
                {"domain":"sub.tracker.example","category":"tracking","confidence":"medium","description":"t","source":"s"},
                {"domain":"sub.tracker.example","category":"tracking","confidence":"medium","description":"t2","source":"s"},
                {"domain":"bad host","category":"advertising","confidence":"high","description":"x","source":"s"}
              ]
            }
        """.trimIndent()
        val res = BlocklistConfigParser.validateAndParse(json)
        assertTrue(res.valid)
        val parsed = res.parsed!!
        assertEquals(3, parsed.metadata.schemaVersion)
        assertEquals("https://example.com/list.json", parsed.updateSource)
        assertTrue(parsed.defaultAllowlist.contains("youtube.com"))
        assertTrue(parsed.defaultAllowlist.contains("google.com"))
        assertFalse(parsed.defaultAllowlist.any { it.contains(' ') })
        assertTrue(parsed.dohResolvers.contains("1.1.1.1"))
        assertTrue(parsed.dohResolvers.contains("8.8.8.8"))
        assertFalse(parsed.dohResolvers.contains("999.1.1.1"))
        // dedup keeps first occurrence
        assertEquals(2, parsed.domains.size)
        assertEquals("s1", parsed.domains["doubleclick.net"]?.source)
        assertEquals("advertising", parsed.domains["doubleclick.net"]?.category)
        assertEquals("high", parsed.domains["doubleclick.net"]?.confidence)
        assertNotNull(parsed.domains["sub.tracker.example"])
        // diagnostics
        assertEquals(5, parsed.diagnostics.totalEntries)
        assertEquals(2, parsed.diagnostics.acceptedEntries)
        assertEquals(2, parsed.diagnostics.duplicateEntries)
        assertTrue(parsed.diagnostics.conflictEntries >= 1)
        assertEquals(1, parsed.diagnostics.invalidEntries)
    }

    @Test
    fun `parser rejects malformed configs and missing domains`() {
        val badJson = "{ not json"
        val r1 = BlocklistConfigParser.validateAndParse(badJson)
        assertFalse(r1.valid)
        assertNotNull(r1.error)

        val missingDomains = """{"schema_version":1,"default_allowlist":["a.com"]}"""
        val r2 = BlocklistConfigParser.validateAndParse(missingDomains)
        assertFalse(r2.valid)
        assertEquals("missing-domains", r2.error)

        val huge = "{" + "\"domains\":[]" + ",\"pad\":\"" + "a".repeat(2 * 1024 * 1024 + 10) + "\"}"
        val r3 = BlocklistConfigParser.validateAndParse(huge, maxBytes = 2 * 1024 * 1024)
        assertFalse(r3.valid)
    }

    @Test
    fun `subdomain block and allow decisions are reliable`() {
        val allow = setOf("safe.ads.example.com")
        val block = mapOf("ads.example.com" to entry("ads.example.com", category = "advertising"))
        // allowlist more specific still matched by suffix logic? allowlist has safe.ads.example.com so subdomain of that allowed
        val a = DnsFilterEngine.decide("deep.safe.ads.example.com", allow, block)
        assertTrue(a.shouldForward)
        // blocked subdomain
        val b = DnsFilterEngine.decide("img.ads.example.com", emptySet(), block)
        assertTrue(b.shouldBlock)
        // parent not matched by child-only block
        val c = DnsFilterEngine.decide("example.com", emptySet(), mapOf("ads.example.com" to entry("ads.example.com")))
        assertTrue(c.shouldForward)
    }

    @Test
    fun `invalid domain inputs fail open to forwarding`() {
        val d = DnsFilterEngine.decide("..bad..", emptySet(), mapOf("bad.com" to entry("bad.com")))
        assertTrue(d.shouldForward)
        assertEquals("invalid-domain-forward", d.reason)
    }

    @Test
    fun `essential domains and subdomains are always forwarded even if in blocklist`() {
        val block = mapOf(
            "google.com" to entry("google.com"),
            "adservice.google.com" to entry("adservice.google.com"),
            "analytics.google.com" to entry("analytics.google.com"),
            "youtube.com" to entry("youtube.com"),
            "googlevideo.com" to entry("googlevideo.com"),
            "googleapis.com" to entry("googleapis.com"),
            "ytimg.com" to entry("ytimg.com"),
            "gstatic.com" to entry("gstatic.com"),
            "accounts.google.com" to entry("accounts.google.com"),
            "icloud.com" to entry("icloud.com")
        )
        val domains = listOf(
            "www.google.com", "adservice.google.com", "analytics.google.com", "play.google.com",
            "youtube.com", "www.youtube.com", "m.youtube.com",
            "googlevideo.com", "r4---sn-a5mek.googlevideo.com", "manifest.googlevideo.com",
            "googleapis.com", "youtubei.googleapis.com", "maps.googleapis.com",
            "i.ytimg.com", "s.ytimg.com",
            "www.gstatic.com", "accounts.google.com",
            "www.icloud.com"
        )
        for (d in domains) {
            val res = DnsFilterEngine.decide(d, emptySet(), block)
            assertTrue("expected forward for essential $d but got ${res.kind}/${res.reason}", res.shouldForward)
            assertFalse("must not block essential $d", res.shouldBlock)
            assertEquals("essential precedence expected for $d", FilterDecisionKind.ALLOW_ESSENTIAL, res.kind)
        }
    }

    @Test
    fun `allowlist precedence forwards blocked domains and subdomains`() {
        val allow = setOf("safe.example.com", "tracker.example.org")
        val block = mapOf(
            "safe.example.com" to entry("safe.example.com"),
            "sub.safe.example.com" to entry("sub.safe.example.com"),
            "tracker.example.org" to entry("tracker.example.org", category = "tracking"),
            "ads.other.com" to entry("ads.other.com")
        )
        val a = DnsFilterEngine.decide("safe.example.com", allow, block)
        assertEquals(FilterDecisionKind.ALLOW_ALLOWLIST, a.kind)
        assertTrue(a.shouldForward)
        val b = DnsFilterEngine.decide("deep.sub.safe.example.com", allow, block)
        assertEquals(FilterDecisionKind.ALLOW_ALLOWLIST, b.kind)
        assertTrue(b.shouldForward)
        val c = DnsFilterEngine.decide("api.tracker.example.org", allow, block)
        assertEquals(FilterDecisionKind.ALLOW_ALLOWLIST, c.kind)
        assertTrue(c.shouldForward)
        // non-allowlisted still blocked
        val d = DnsFilterEngine.decide("img.ads.other.com", allow, block)
        assertTrue(d.shouldBlock)
    }
}
