package com.hermes.mobile.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.crypto.tink.Aead
import java.io.File
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MobileConfigStoreTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val legacyToken = stringPreferencesKey("mobile_token_ciphertext_v1")
    private val first = GatewayProfile("first", "First", "https://first.example")
    private val second = GatewayProfile("second", "Second", "https://second.example")

    @Test
    fun tokenlessProfileNeverInheritsLegacyMirror() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "settings.preferences_pb")
        }
        val repository = DataStoreMobileConfigRepository(store) { PassthroughAead }
        repository.saveProfile(first, "first-token")
        store.edit { it[legacyToken] = encode("first-token") }

        repository.saveProfile(second, null)
        assertEquals(second.id, repository.settings.first().activeProfileId)
        assertNull(repository.readToken())
        assertFalse(repository.hasToken.first())
        assertFalse(repository.hasTokenFor(second.id))

        repository.saveProfile(second, null)
        repository.selectProfile(first.id)
        assertEquals("first-token", repository.readToken())
        assertNull(repository.readToken(second.id))
    }

    @Test
    fun phaseOneTokenMigratesOnlyToDefaultProfile() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "settings.preferences_pb")
        }
        store.edit {
            it[stringPreferencesKey("mobile_gateway_url")] = first.gatewayUrl
            it[legacyToken] = encode("legacy-token")
        }
        val repository = DataStoreMobileConfigRepository(store) { PassthroughAead }
        val defaultId = MobileSettingsState.DEFAULT_PROFILE_ID
        assertEquals("legacy-token", repository.readToken())
        assertNull(repository.readToken(second.id))

        repository.saveProfile(second, null, activate = false)
        assertEquals(defaultId, repository.settings.first().activeProfileId)
        repository.selectProfile(second.id)
        assertNull(repository.readToken())
        assertEquals("legacy-token", repository.readToken(defaultId))
        assertNull(store.data.first()[legacyToken])
    }

    @Test
    fun changingGatewayUrlDropsPreviousProfileIdAndToken() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "settings.preferences_pb")
        }
        val repository = DataStoreMobileConfigRepository(store) { PassthroughAead }
        repository.saveProfile(first, "first-token")

        val updated = repository.saveProfile(first.copy(gatewayUrl = second.gatewayUrl), null)

        assertNotEquals(first.id, updated.id)
        assertEquals(listOf(updated), repository.settings.first().profiles)
        assertEquals(updated.id, repository.settings.first().activeProfileId)
        assertNull(repository.readToken(first.id))
        assertNull(repository.readToken(updated.id))
    }

    private fun encode(token: String): String = Base64.getEncoder().encodeToString(token.toByteArray())

    private object PassthroughAead : Aead {
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray = plaintext
        override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray = ciphertext
    }
}
