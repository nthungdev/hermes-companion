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
                "ticket_endpoint" to "/api/ws/ticket",
                "model" to "claude-sonnet-5-5",
            ),
        )
        assertEquals(ConfigSource.ADB_ACTION, result.source)
        assertEquals("https://hermes.example.com", result.config.url)
        assertEquals("hermes.example.com", result.config.host)
        assertEquals("sk-abc123", result.config.token)
        assertEquals("/api/ws/ticket", result.config.ticketEndpoint)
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

    @Test
    fun confirmationRules() {
        // Deep links always ask.
        assertTrue(ConfigIntentParser.requiresConfirmation(ConfigSource.DEEP_LINK, null, "a.com"))
        // ADB first-time setup and same-host updates save directly.
        assertFalse(ConfigIntentParser.requiresConfirmation(ConfigSource.ADB_ACTION, "", "a.com"))
        assertFalse(ConfigIntentParser.requiresConfirmation(ConfigSource.ADB_ACTION, "https://a.com:8642", "a.com"))
        // Switching to another host asks, whoever sent it.
        assertTrue(ConfigIntentParser.requiresConfirmation(ConfigSource.ADB_ACTION, "https://a.com", "b.com"))
    }
}
