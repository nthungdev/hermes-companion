package com.hermes.mobile.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.hermes.mobile.ui.theme.AccentPreset
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ChatTextSize
import com.hermes.mobile.ui.theme.ColorSource
import com.hermes.mobile.ui.theme.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
