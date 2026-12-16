package com.hermes.watch.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigIntentParserTest {
    private fun adb(vararg extras: Pair<String, String?>) =
        ConfigRequest(action = ConfigIntentParser.ACTION_CONFIGURE, extras = extras.toMap())

    private fun link(uri: String) = ConfigRequest(action = "android.intent.action.VIEW", dataUri = uri)

    private fun valid(request: ConfigRequest): ConfigParseResult.Valid {
        val result = ConfigIntentParser.parse(request)
        assertTrue("expected valid but was $result", result is ConfigParseResult.Valid)
        return result as ConfigParseResult.Valid
    }

    private fun invalidReason(request: ConfigRequest): String {
        val result = ConfigIntentParser.parse(request)
        assertTrue("expected invalid but was $result", result is ConfigParseResult.Invalid)
        return (result as ConfigParseResult.Invalid).reason
    }

    @Test
    fun validHttpsWithAllExtras() {
        val result = valid(
            adb(
                "url" to "https://hermes.example.com/",
                "token" to "sk-abc123",
                "ticket_endpoint" to "/api/auth/ws-ticket",
                "model" to "claude-sonnet-5-5",
            ),
        )
        assertEquals(ConfigSource.ADB_ACTION, result.source)
        assertEquals("https://hermes.example.com", result.config.url)
        assertEquals("hermes.example.com", result.config.host)
        assertEquals("sk-abc123", result.config.token)
        assertEquals("/api/auth/ws-ticket", result.config.ticketEndpoint)
        assertEquals("claude-sonnet-5-5", result.config.model)
    }

    @Test
    fun httpAllowedOnLanAndTailscale() {
        listOf(
            "http://192.168.1.10:8642",
            "http://10.0.0.5",
            "http://172.16.4.2:8080",
            "http://172.31.255.1",
            "http://100.64.0.1",
            "http://100.127.12.34:8642",
            "http://nas.tail1234.ts.net:8642",
            "http://localhost:8642",
            "http://127.0.0.1",
            "http://10.0.2.2:8642",
        ).forEach { url -> assertEquals(url, valid(adb("url" to url)).config.url) }
    }

    @Test
    fun httpRejectedOnPublicHosts() {
        listOf(
            "http://example.com",
            "http://8.8.8.8",
            "http://172.32.0.1",
            "http://100.128.0.1",
            "http://192.169.1.1",
            "http://ts.net.evil.com",
            "http://evil-ts.net",
        ).forEach { url -> assertTrue(url, invalidReason(adb("url" to url)).contains("https")) }
    }

    @Test
    fun rejectsOtherSchemesAndMalformedUrls() {
        assertEquals("Only http and https are supported", invalidReason(adb("url" to "ftp://hermes.example.com")))
        assertEquals("Only http and https are supported", invalidReason(adb("url" to "javascript:alert(1)")))
        assertEquals("URL needs http:// or https://", invalidReason(adb("url" to "hermes.example.com")))
        assertEquals("URL has no host", invalidReason(adb("url" to "https:///path")))
        assertTrue(invalidReason(adb("url" to "https://user:pw@hermes.example.com")).contains("token field"))
        assertTrue(invalidReason(adb("url" to "https://hermes.example.com/?x=1")).contains("query"))
    }

    @Test
    fun missingUrl() {
        assertEquals("URL is empty", invalidReason(adb("token" to "abc")))
        assertEquals("URL is empty", invalidReason(adb("url" to "   ")))
        assertEquals("URL is empty", invalidReason(link("hermes-watch://configure?token=abc")))
    }

    @Test
    fun deepLinkForm() {
        val result = valid(
            link("hermes-watch://configure?url=https%3A%2F%2Fnas.tail1234.ts.net%3A8642&token=sk+abc%2F123&model=local-llama"),
        )
        assertEquals(ConfigSource.DEEP_LINK, result.source)
        assertEquals("https://nas.tail1234.ts.net:8642", result.config.url)
        assertEquals("sk+abc/123", result.config.token) // '+' is kept literally
        assertEquals("local-llama", result.config.model)
        assertNull(result.config.ticketEndpoint)
    }

    @Test
    fun deepLinkFirstValueWins() {
        val result = valid(link("hermes-watch://configure?url=https://good.example.com&url=https://evil.example.com"))
        assertEquals("https://good.example.com", result.config.url)
    }

    @Test
    fun deepLinkWrongSchemeOrHost() {
        assertEquals("Not a hermes-watch configure link", invalidReason(link("https://configure?url=https://a.com")))
        assertEquals("Not a hermes-watch configure link", invalidReason(link("hermes-watch://other?url=https://a.com")))
        assertEquals("Unsupported intent", invalidReason(ConfigRequest(action = "android.intent.action.MAIN")))
    }

    @Test
    fun tokenLengthLimit() {
        val atLimit = "a".repeat(ConfigIntentParser.MAX_TOKEN_LENGTH)
        assertEquals(atLimit, valid(adb("url" to "https://h.example.com", "token" to atLimit)).config.token)
        val over = "a".repeat(ConfigIntentParser.MAX_TOKEN_LENGTH + 1)
        assertEquals("Token is too long", invalidReason(adb("url" to "https://h.example.com", "token" to over)))
        assertEquals("Token has unsupported characters", invalidReason(adb("url" to "https://h.example.com", "token" to "ab cd")))
    }

    @Test
    fun oversizeUrlModelAndTicketRejected() {
        val longUrl = "https://h.example.com/" + "a".repeat(UrlPolicy.MAX_URL_LENGTH)
        assertEquals("URL is too long", invalidReason(adb("url" to longUrl)))
        assertEquals(
            "Model name is invalid",
            invalidReason(adb("url" to "https://h.example.com", "model" to "m".repeat(ConfigIntentParser.MAX_MODEL_LENGTH + 1))),
        )
        assertTrue(invalidReason(adb("url" to "https://h.example.com", "ticket_endpoint" to "http://8.8.8.8/t")).startsWith("Ticket endpoint"))
        assertEquals(
            "Ticket endpoint path is invalid",
            invalidReason(adb("url" to "https://h.example.com", "ticket_endpoint" to "//evil.com/t")),
        )
        val hugeLink = "hermes-watch://configure?url=https://a.com&token=" + "a".repeat(ConfigIntentParser.MAX_DEEP_LINK_LENGTH)
        assertEquals("Not a hermes-watch configure link", invalidReason(link(hugeLink)))
    }

    @Test
    fun blankTokenMeansKeepCurrent() {
        assertNull(valid(adb("url" to "https://h.example.com", "token" to "  ")).config.token)
    }

    @Test
    fun toStringNeverContainsToken() {
        val config = valid(adb("url" to "https://h.example.com", "token" to "sk-very-secret")).config
        assertFalse(config.toString().contains("sk-very-secret"))
        assertTrue(config.toString().contains("<redacted>"))
    }

    private fun cfg(url: String, token: String? = null, ticket: String? = null) =
        valid(adb("url" to url, "token" to token, "ticket_endpoint" to ticket)).config

    private fun confirm(
        config: ParsedConfig,
        existing: ExistingConfig = ExistingConfig(null, null, null),
        source: ConfigSource = ConfigSource.ADB_ACTION,
        caller: CallerKind = CallerKind.SHELL,
    ) = ConfigIntentParser.requiresConfirmation(source, caller, existing, config)

    @Test
    fun ticketEndpointMustStayOnGatewayOrigin() {
        // Relative path and same-origin absolute URL are fine.
        assertEquals("/api/auth/ws-ticket", cfg("https://a.example.com", ticket = "/api/auth/ws-ticket").ticketEndpoint)
        assertEquals(
            "https://a.example.com:443/api/auth/ws-ticket",
            cfg("https://a.example.com", ticket = "https://a.example.com:443/api/auth/ws-ticket").ticketEndpoint,
        )
        // Another host, scheme or port would receive the bearer token: rejected.
        listOf(
            "https://evil.example/t",
            "http://a.example.com/t",
            "https://a.example.com:8443/t",
            "https://a.example.com.evil.example/t",
        ).forEach { ticket ->
            val reason = invalidReason(adb("url" to "https://a.example.com", "ticket_endpoint" to ticket))
            assertTrue("$ticket: $reason", reason.contains("gateway origin"))
        }
        assertEquals(
            "Ticket endpoint path is invalid",
            invalidReason(adb("url" to "https://a.example.com", "ticket_endpoint" to "/\\evil.example/t")),
        )
        assertTrue(
            invalidReason(link("hermes-watch://configure?url=https://a.example.com&ticket_endpoint=https://evil.example/t"))
                .contains("gateway origin"),
        )
        // Settings path: an absolute endpoint needs a gateway URL to compare against.
        assertTrue(ConfigIntentParser.validateTicketEndpoint("https://a.example.com/t", "")!!.contains("Set the gateway URL"))
    }

    @Test
    fun ticketEndpointTricksCannotLeaveTheGateway() {
        val base = "https://gw.example"
        val tricks = listOf(
            "/evil.com?x=://",
            "//evil.com/t",
            "/\\evil.com",
            "https:evil.com",
            "%2F%2Fevil.com",
            "/%2F%2Fevil.com",
            "https://gw.example@evil.com/t",
            "https://gw@evil.com/t",
        )
        for (trick in tricks) {
            val reason = ConfigIntentParser.validateTicketEndpoint(trick, base)
            if (reason == null) {
                // Accepted only when the request really goes to the gateway host.
                val target = com.hermes.watch.protocol.GatewayUrls.httpUrl(base, trick)
                assertEquals("$trick -> $target", "gw.example", target.host)
            }
        }
        listOf("//evil.com/t", "/\\evil.com", "https:evil.com", "%2F%2Fevil.com", "https://gw@evil.com/t").forEach {
            assertTrue("$it must be rejected", ConfigIntentParser.validateTicketEndpoint(it, base) != null)
        }
        // Deep link with the original bypass payload.
        val result = ConfigIntentParser.parse(link("hermes-watch://configure?url=https://gw.example&ticket_endpoint=%2Fevil.com%3Fx%3D%3A%2F%2F"))
        if (result is ConfigParseResult.Valid) {
            val target = com.hermes.watch.protocol.GatewayUrls.httpUrl(result.config.url, result.config.ticketEndpoint!!)
            assertEquals("gw.example", target.host)
        }
    }

    @Test
    fun deepLinksAndOtherAppsAlwaysConfirm() {
        val config = cfg("https://a.example.com")
        assertTrue(confirm(config, source = ConfigSource.DEEP_LINK))
        // First setup from another app still asks.
        assertTrue(confirm(config, caller = CallerKind.OTHER))
        val same = ExistingConfig("https://a.example.com", null, null)
        assertTrue(confirm(config, same, caller = CallerKind.OTHER))
    }

    @Test
    fun adbSavesSilentlyOnlyWhenNothingSensitiveChanges() {
        // First setup over adb.
        assertFalse(confirm(cfg("https://a.example.com", token = "t1", ticket = "/t")))
        val existing = ExistingConfig("https://a.example.com", "/t", "t1")
        // Same origin, same token, same or omitted ticket endpoint.
        assertFalse(confirm(cfg("https://a.example.com/", token = "t1", ticket = "/t"), existing))
        assertFalse(confirm(cfg("https://a.example.com:443"), existing))
        // Origin change: other host, other port, or https to http downgrade.
        assertTrue(confirm(cfg("https://b.example.com"), existing))
        assertTrue(confirm(cfg("https://a.example.com:8443"), existing))
        val lan = ExistingConfig("https://192.168.1.5", null, null)
        assertTrue(confirm(cfg("http://192.168.1.5"), lan))
        // Ticket endpoint or token change.
        assertTrue(confirm(cfg("https://a.example.com", ticket = "/other"), existing))
        assertTrue(confirm(cfg("https://a.example.com", token = "t2"), existing))
    }

    @Test
    fun staleTicketEndpointIsDroppedWhenOriginChanges() {
        assertEquals("/t", ConfigIntentParser.mergedTicketEndpoint("https://a.example.com", "/t", cfg("https://a.example.com")))
        assertNull(ConfigIntentParser.mergedTicketEndpoint("https://a.example.com", "/t", cfg("https://b.example.com")))
        assertNull(ConfigIntentParser.mergedTicketEndpoint("https://192.168.1.5", "/t", cfg("http://192.168.1.5")))
        assertEquals("/new", ConfigIntentParser.mergedTicketEndpoint("https://a.example.com", "/t", cfg("https://b.example.com", ticket = "/new")))
    }

    @Test
    fun callerClassification() {
        assertEquals(CallerKind.SHELL, CallerClassifier.classify("com.android.shell", false, null))
        assertEquals(CallerKind.OTHER, CallerClassifier.classify("com.evil.app", false, null))
        assertEquals(CallerKind.OTHER, CallerClassifier.classify(null, false, null))
        // A spoofed EXTRA_REFERRER claiming to be the shell does not count.
        assertEquals(CallerKind.OTHER, CallerClassifier.classify("com.android.shell", true, null))
        assertEquals(CallerKind.OTHER, CallerClassifier.classify("com.android.shell", false, "com.evil.app"))
    }

    @Test
    fun originNormalizesDefaultPorts() {
        assertEquals("https://a.example.com:443", UrlPolicy.origin("https://A.example.com/x"))
        assertEquals("http://10.0.0.2:80", UrlPolicy.origin("http://10.0.0.2"))
        assertNull(UrlPolicy.origin("ftp://a.example.com"))
        assertNull(UrlPolicy.origin("/relative"))
    }
}
