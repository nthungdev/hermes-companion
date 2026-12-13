package com.hermes.mobile.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrConfigureParserTest {
    @Test
    fun parsesValidHttpsConfigureLinkWithAllFieldsAndRedactsToken() {
        val raw = "hermes-watch://configure?url=https%3A%2F%2Fhermes.example.com%2F&" +
            "token=tok%2Babc&model=claude-sonnet-4-5&ticket_endpoint=%2Fapi%2Fws%2Fticket"

        val result = QrConfigureParser.parse(raw)
        assertTrue(result is QrConfigureParseResult.Valid)
        val config = (result as QrConfigureParseResult.Valid).config

        assertEquals("https://hermes.example.com", config.url)
        assertEquals("hermes.example.com", config.host)
        assertEquals("tok+abc", config.token)
        assertEquals("claude-sonnet-4-5", config.model)
        assertEquals("/api/ws/ticket", config.ticketEndpoint)
        assertFalse(config.toString().contains("tok+abc"))
        assertTrue(config.toString().contains("<redacted>"))
    }

    @Test
    fun allowsPrivateNetworkPlainHttpAndRejectsPublicHttp() {
        val lan = QrConfigureParser.parse("hermes-watch://configure?url=http%3A%2F%2F192.168.8.240%3A8643")
        assertTrue(lan is QrConfigureParseResult.Valid)

        val tailscale = QrConfigureParser.parse("hermes-watch://configure?url=http%3A%2F%2Fmybox.ts.net%3A8643")
        assertTrue(tailscale is QrConfigureParseResult.Valid)

        val publicHttp = QrConfigureParser.parse("hermes-watch://configure?url=http%3A%2F%2Fexample.com")
        assertTrue(publicHttp is QrConfigureParseResult.Invalid)
        assertTrue((publicHttp as QrConfigureParseResult.Invalid).reason.contains("https", ignoreCase = true))
    }

    @Test
    fun rejectsCrossOriginTicketEndpointAndPathTricks() {
        val crossOrigin = QrConfigureParser.parse(
            "hermes-watch://configure?url=https%3A%2F%2Fhermes.example.com&" +
                "ticket_endpoint=https%3A%2F%2Fevil.example.com%2Fticket",
        )
        assertTrue(crossOrigin is QrConfigureParseResult.Invalid)

        val protocolRelative = QrConfigureParser.parse(
            "hermes-watch://configure?url=https%3A%2F%2Fhermes.example.com&ticket_endpoint=%2F%2Fevil.com",
        )
        assertTrue(protocolRelative is QrConfigureParseResult.Invalid)
    }

    @Test
    fun rejectsWrongSchemeAndDuplicateUrlSmugglingUsesFirstValue() {
        val wrongScheme = QrConfigureParser.parse("https://example.com?url=https://hermes.example.com")
        assertTrue(wrongScheme is QrConfigureParseResult.Invalid)

        val firstWins = QrConfigureParser.parse(
            "hermes-watch://configure?url=https%3A%2F%2Ftrusted.example.com&url=http%3A%2F%2F127.0.0.1",
        )
        assertTrue(firstWins is QrConfigureParseResult.Valid)
        assertEquals("https://trusted.example.com", (firstWins as QrConfigureParseResult.Valid).config.url)
    }
}
