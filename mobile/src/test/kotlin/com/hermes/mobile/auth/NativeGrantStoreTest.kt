package com.hermes.mobile.auth

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.hermes.mobile.testing.fakeTokens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class NativeGrantStoreTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val grantsKey = stringPreferencesKey("mobile_native_grants_v1")

    private fun aead(): Aead {
        AeadConfig.register()
        return KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    @Test
    fun roundTripsTokensEncryptedPerProfile() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        val key = aead()
        val store = DataStoreNativeGrantStore(dataStore) { key }
        val tokens = fakeTokens("round-trip")

        store.save("p1", "https://gw.example", tokens)

        val read = store.read("p1")!!
        assertEquals("https://gw.example", read.gatewayUrl)
        assertEquals(tokens, read.tokens)
        assertNull(store.read("p2"))
        assertEquals(mapOf("p1" to NativeSignInStatus.SignedIn), store.statuses.first())

        val raw = dataStore.data.first()[grantsKey]!!
        assertFalse("tokens must be encrypted at rest", raw.contains("fake-access") || raw.contains("fake-refresh"))
        assertFalse(read.toString().contains("fake-access"))
    }

    @Test
    fun ciphertextMovedToAnotherProfileDoesNotDecrypt() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        val store = DataStoreNativeGrantStore(dataStore, aead().let { k -> { k } })
        store.save("p1", "https://gw.example", fakeTokens())
        val raw = dataStore.data.first()[grantsKey]!!
        dataStore.edit { it[grantsKey] = raw.replace("\"p1\"", "\"p2\"") }

        assertNull(store.read("p2"))
    }

    @Test
    fun signInRequiredDropsTokensUntilNextSave() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        val store = DataStoreNativeGrantStore(dataStore, aead().let { k -> { k } })
        store.save("p1", "https://gw.example", fakeTokens("old"))

        store.markSignInRequired("p1")
        assertNull(store.read("p1"))
        assertEquals(NativeSignInStatus.SignInRequired, store.statuses.first().statusFor("p1"))

        store.save("p1", "https://gw.example", fakeTokens("new"))
        assertEquals("fake-access-new", store.read("p1")!!.tokens.accessToken)
        assertEquals(NativeSignInStatus.SignedIn, store.statuses.first().statusFor("p1"))
    }

    @Test
    fun clearSignsOutWithoutTouchingOtherProfiles() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        val store = DataStoreNativeGrantStore(dataStore, aead().let { k -> { k } })
        store.save("p1", "https://one.example", fakeTokens("1"))
        store.save("p2", "https://two.example", fakeTokens("2"))
        store.markSignInRequired("p3")

        store.clear("p1")
        store.clear("p3")

        assertNull(store.read("p1"))
        assertEquals("fake-access-2", store.read("p2")!!.tokens.accessToken)
        val statuses = store.statuses.first()
        assertEquals(NativeSignInStatus.SignedOut, statuses.statusFor("p1"))
        assertEquals(NativeSignInStatus.SignedOut, statuses.statusFor("p3"))
        assertEquals(NativeSignInStatus.SignedIn, statuses.statusFor("p2"))
        assertTrue(statuses.statusFor(null) == NativeSignInStatus.SignedOut)
    }

    @Test
    fun corruptRecordReadsAsNoGrant() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        val store = DataStoreNativeGrantStore(dataStore, aead().let { k -> { k } })
        dataStore.edit { it[grantsKey] = """{"p1":"not-base64!"}""" }

        assertNull(store.read("p1"))
    }

    @Test
    fun grantHistoryOutlivesSignOutAndTheGatewayEndingTheSession() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        val key = aead()
        val store = DataStoreNativeGrantStore(dataStore) { key }

        assertFalse(store.hasGrantHistory("p1"))
        store.save("p1", "https://gw.example", fakeTokens())
        store.markSignInRequired("p1")
        assertTrue(store.hasGrantHistory("p1"))

        store.clear("p1")
        assertNull(store.read("p1"))
        assertTrue("a sign-out keeps the history", store.hasGrantHistory("p1"))
        assertFalse(store.hasGrantHistory("p2"))
        val raw = dataStore.data.first()[stringPreferencesKey("mobile_native_grant_history_v1")]!!
        assertFalse("the history holds no token", raw.contains("fake-access") || raw.contains("fake-refresh"))
    }

    @Test
    fun aSignInRequiredMarkFromBeforeTheHistoryKeyCountsAsHistory() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        dataStore.edit { it[stringPreferencesKey("mobile_native_sign_in_required_v1")] = "[\"p1\"]" }
        val store = DataStoreNativeGrantStore(dataStore) { aead() }

        assertTrue(store.hasGrantHistory("p1"))
    }

    @Test
    fun deletingAProfileDropsItsGrantHistory() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(temporaryFolder.root, "grants.preferences_pb")
        }
        val key = aead()
        val store = DataStoreNativeGrantStore(dataStore) { key }
        store.save("p1", "https://gw.example", fakeTokens())
        store.save("p2", "https://gw.example", fakeTokens())

        store.delete("p1")

        // A profile created later under the same id starts without history, so it may use its static key.
        assertFalse(store.hasGrantHistory("p1"))
        assertNull(store.read("p1"))
        assertTrue(store.hasGrantHistory("p2"))
    }
}
