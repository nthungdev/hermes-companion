package com.hermes.watch.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreRepositoriesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var file: File
    private lateinit var store: DataStore<Preferences>

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        file = File(tmp.root, "hermes.preferences_pb")
        store = PreferenceDataStoreFactory.create(scope = scope) { file }
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun settings_roundTripAndDefaults() = runBlocking {
        val repo = DataStoreSettingsRepository(store)
        val defaults = repo.settings.first()
        assertEquals("", defaults.gatewayUrl)
        assertTrue(defaults.autoListen)
        assertEquals(1.0f, defaults.ttsSpeed)
        assertEquals(LinkStatus.OFFLINE, repo.linkStatus.first())

        repo.update {
            it.copy(
                gatewayUrl = "https://h.example.com",
                modelOverride = "m1",
                profileId = "work-profile",
                ttsSpeed = 1.3f,
                autoListen = false,
                ticketEndpoint = "/t",
            )
        }
        repo.setLinkStatus(LinkStatus.CONNECTED)
        val saved = repo.settings.first()
        assertEquals("https://h.example.com", saved.gatewayUrl)
        assertEquals("m1", saved.modelOverride)
        assertEquals("work-profile", saved.profileId)
        assertEquals(1.3f, saved.ttsSpeed)
        assertFalse(saved.autoListen)
        assertEquals("/t", saved.ticketEndpoint)
        assertEquals(LinkStatus.CONNECTED, repo.linkStatus.first())

        repo.update { it.copy(modelOverride = null, profileId = null) }
        assertNull(repo.settings.first().modelOverride)
        assertNull(repo.settings.first().profileId)
    }

    @Test
    fun sessionCache_upsertKeepsTitleAndOrder() = runBlocking {
        val cache = DataStoreSessionCache(store, maxEntries = 3)
        cache.save(listOf(SessionSummary("a", "Alpha", 1, null), SessionSummary("b", "Beta", 2, "p")))
        cache.upsert(SessionSummary("b", null, 3, "new preview"))
        cache.upsert(SessionSummary("c", "Gamma", 4, null))
        cache.upsert(SessionSummary("d", "Delta", 5, null))
        val loaded = cache.load()
        assertEquals(listOf("d", "c", "b"), loaded.map { it.id })
        assertEquals("Beta", loaded.last().title)
        assertEquals("new preview", loaded.last().preview)
    }

    @Test
    fun sessionCache_corruptJsonReadsEmpty() {
        assertEquals(emptyList<SessionSummary>(), DataStoreSessionCache.decode("{not json"))
    }

    @Test
    fun quickPrompts_defaultsAndCleanup() = runBlocking {
        val repo = DataStoreQuickPromptsRepository(store)
        assertEquals(listOf("Status check", "Summarize inbox", "Check homelab"), repo.prompts.first())
        repo.setPrompts(listOf(" Weather ", "", "Weather", "x".repeat(300)))
        val prompts = repo.prompts.first()
        assertEquals("Weather", prompts[0])
        assertEquals(2, prompts.size)
        assertEquals(QuickPromptsRepository.MAX_PROMPT_LENGTH, prompts[1].length)
    }

    @Test
    fun tokenStore_keepsCiphertextOnly() = runBlocking {
        AeadConfig.register()
        val aead = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        val tokens = TinkTokenStore(store) { aead }
        val secret = "sk-hermes-secret-token-1234567890"

        assertFalse(tokens.hasToken.first())
        tokens.write(secret)
        assertTrue(tokens.hasToken.first())
        assertEquals(secret, tokens.read())

        val stored = store.data.first()[Keys.TOKEN_CIPHERTEXT]!!
        assertNotEquals(secret, stored)
        assertFalse(stored.contains(secret))
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains(secret))

        // A different key (for example after a Keystore reset) reads as "no token" instead of crashing.
        val otherAead = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        assertNull(TinkTokenStore(store) { otherAead }.read())

        tokens.write(null)
        assertFalse(tokens.hasToken.first())
        assertNull(tokens.read())
    }
}
