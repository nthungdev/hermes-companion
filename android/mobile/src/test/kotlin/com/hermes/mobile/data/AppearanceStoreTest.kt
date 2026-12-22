package com.hermes.mobile.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.hermes.mobile.ui.chat.BriefArtwork
import com.hermes.mobile.ui.theme.AccentPreset
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ChatTextSize
import com.hermes.mobile.ui.theme.ColorSource
import com.hermes.mobile.ui.theme.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppearanceStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun kotlinx.coroutines.test.TestScope.newStore() = PreferenceDataStoreFactory.create(scope = backgroundScope) {
        folder.newFile("appearance.preferences_pb")
    }

    @Test
    fun defaultsAreSystemModeAndHermesColors() = runTest {
        val repository = DataStoreAppearanceRepository(newStore())
        assertEquals(AppearanceSettings(), repository.settings.first())
        assertEquals(ThemeMode.SYSTEM, repository.settings.first().mode)
        assertEquals(ColorSource.Preset(AccentPreset.HERMES), repository.settings.first().colors)
    }

    @Test
    fun persistsEveryField() = runTest {
        val store = newStore()
        val repository = DataStoreAppearanceRepository(store)
        repository.setMode(ThemeMode.DARK)
        repository.setColors(ColorSource.Preset(AccentPreset.TEAL))
        repository.setPureBlack(true)
        repository.setChatTextSize(ChatTextSize.LARGE)
        val expected = AppearanceSettings(ThemeMode.DARK, ColorSource.Preset(AccentPreset.TEAL), true, ChatTextSize.LARGE)
        assertEquals(expected, DataStoreAppearanceRepository(store).settings.first())

        repository.setColors(ColorSource.Dynamic)
        assertEquals(ColorSource.Dynamic, repository.settings.first().colors)
    }

    @Test
    fun unknownStoredValuesFallBackToDefaults() = runTest {
        val store = newStore()
        store.edit {
            it[DataStoreAppearanceRepository.MODE] = "SEPIA"
            it[DataStoreAppearanceRepository.COLORS] = "PLAID"
            it[DataStoreAppearanceRepository.CHAT_TEXT_SIZE] = "HUGE"
        }
        assertEquals(AppearanceSettings(), DataStoreAppearanceRepository(store).settings.first())
    }

    @Test
    fun devicePreferenceDefaultsMatchChatAndTasksConsumers() = runTest {
        val repository = DataStoreAppearanceRepository(newStore())
        val prefs = repository.devicePreferences.first()
        assertEquals(BriefArtwork.SUNRISE, prefs.briefArtwork)
        assertFalse(prefs.reduceMotion)
        assertTrue(prefs.inAppAlertsEnabled)
    }

    @Test
    fun persistsDevicePreferencesIndependentlyFromAppearanceSettings() = runTest {
        val store = newStore()
        val repository = DataStoreAppearanceRepository(store)
        repository.setMode(ThemeMode.LIGHT)
        repository.setPureBlack(true)
        repository.setBriefArtwork(BriefArtwork.MOONLIGHT)
        repository.setReduceMotion(true)
        repository.setInAppAlertsEnabled(false)

        val reopened = DataStoreAppearanceRepository(store)
        assertEquals(
            AppearanceSettings(mode = ThemeMode.LIGHT, pureBlack = true),
            reopened.settings.first(),
        )
        assertEquals(
            DevicePreferences(
                briefArtwork = BriefArtwork.MOONLIGHT,
                reduceMotion = true,
                inAppAlertsEnabled = false,
            ),
            reopened.devicePreferences.first(),
        )

        reopened.setBriefArtwork(BriefArtwork.NONE)
        assertEquals(BriefArtwork.NONE, reopened.devicePreferences.first().briefArtwork)
        assertEquals(ThemeMode.LIGHT, reopened.settings.first().mode)
    }

    @Test
    fun unknownDevicePreferenceValuesFallBackToDefaults() = runTest {
        val store = newStore()
        store.edit {
            it[DataStoreAppearanceRepository.BRIEF_ARTWORK] = "AURORA"
        }
        assertEquals(DevicePreferences(), DataStoreAppearanceRepository(store).devicePreferences.first())
    }

    @Test
    fun inMemoryRepositoryAndBindingsExposeChatAndTasksSlices() = runTest {
        val repo = InMemoryAppearanceRepository()
        repo.setBriefArtwork(BriefArtwork.NONE)
        repo.setReduceMotion(true)
        repo.setInAppAlertsEnabled(false)

        val bindings = DevicePreferenceBindings(
            preferences = repo.devicePreferences.first(),
        )
        assertEquals(ChatPreferenceBinding(BriefArtwork.NONE, reduceMotion = true), bindings.forChat)
        assertEquals(TasksPreferenceBinding(inAppAlertsEnabled = false, reduceMotion = true), bindings.forTasks)
    }
}
