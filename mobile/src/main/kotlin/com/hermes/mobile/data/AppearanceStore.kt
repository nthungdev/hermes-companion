package com.hermes.mobile.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.hermes.mobile.ui.theme.AccentPreset
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ChatTextSize
import com.hermes.mobile.ui.theme.ColorSource
import com.hermes.mobile.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.IOException

/** Appearance settings: mode, colors, pure black and chat text size. Changes apply live wherever collected. */
interface AppearanceRepository {
    val settings: Flow<AppearanceSettings>
    suspend fun setMode(mode: ThemeMode)
    suspend fun setColors(colors: ColorSource)
    suspend fun setPureBlack(enabled: Boolean)
    suspend fun setChatTextSize(size: ChatTextSize)
}

class DataStoreAppearanceRepository(private val store: DataStore<Preferences>) : AppearanceRepository {
    // A read error (for example a corrupt file) falls back to the defaults instead of failing the app scope.
    override val settings: Flow<AppearanceSettings> = store.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map(::parse)
        .distinctUntilChanged()

    override suspend fun setMode(mode: ThemeMode) {
        store.edit { it[MODE] = mode.name }
    }

    override suspend fun setColors(colors: ColorSource) {
        store.edit { it[COLORS] = encodeColors(colors) }
    }

    override suspend fun setPureBlack(enabled: Boolean) {
        store.edit { it[PURE_BLACK] = enabled }
    }

    override suspend fun setChatTextSize(size: ChatTextSize) {
        store.edit { it[CHAT_TEXT_SIZE] = size.name }
    }

    internal companion object {
        val MODE = stringPreferencesKey("appearance_mode_v1")
        val COLORS = stringPreferencesKey("appearance_colors_v1")
        val PURE_BLACK = booleanPreferencesKey("appearance_pure_black_v1")
        val CHAT_TEXT_SIZE = stringPreferencesKey("appearance_chat_text_size_v1")
        private const val DYNAMIC = "dynamic"

        /** Unknown or removed values fall back to the defaults instead of failing. */
        fun parse(prefs: Preferences): AppearanceSettings {
            val defaults = AppearanceSettings()
            return AppearanceSettings(
                mode = prefs[MODE].toEnum(defaults.mode),
                colors = decodeColors(prefs[COLORS]) ?: defaults.colors,
                pureBlack = prefs[PURE_BLACK] ?: defaults.pureBlack,
                chatTextSize = prefs[CHAT_TEXT_SIZE].toEnum(defaults.chatTextSize),
            )
        }

        fun encodeColors(colors: ColorSource): String = when (colors) {
            ColorSource.Dynamic -> DYNAMIC
            is ColorSource.Preset -> colors.preset.name
        }

        fun decodeColors(raw: String?): ColorSource? = when (raw) {
            null -> null
            DYNAMIC -> ColorSource.Dynamic
            else -> AccentPreset.entries.firstOrNull { it.name == raw }?.let(ColorSource::Preset)
        }

        private inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
            this?.let { raw -> enumValues<E>().firstOrNull { it.name == raw } } ?: default
    }
}

/** In-memory store for tests and previews. */
class InMemoryAppearanceRepository(initial: AppearanceSettings = AppearanceSettings()) : AppearanceRepository {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<AppearanceSettings> = state

    override suspend fun setMode(mode: ThemeMode) = state.update { it.copy(mode = mode) }
    override suspend fun setColors(colors: ColorSource) = state.update { it.copy(colors = colors) }
    override suspend fun setPureBlack(enabled: Boolean) = state.update { it.copy(pureBlack = enabled) }
    override suspend fun setChatTextSize(size: ChatTextSize) = state.update { it.copy(chatTextSize = size) }
}
