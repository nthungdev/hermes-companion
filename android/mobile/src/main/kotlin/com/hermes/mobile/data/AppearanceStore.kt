package com.hermes.mobile.data

import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.hermes.mobile.ui.chat.BriefArtwork
import com.hermes.mobile.ui.theme.AccentPreset
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ChatTextSize
import com.hermes.mobile.ui.theme.ColorSource
import com.hermes.mobile.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.IOException

/**
 * Local device preferences stored alongside appearance settings.
 * These never leave the phone and are separate from gateway credentials and server-side options.
 */
@Immutable
data class DevicePreferences(
    val briefArtwork: BriefArtwork = BriefArtwork.SUNRISE,
    val reduceMotion: Boolean = false,
    val inAppAlertsEnabled: Boolean = true,
)

/** Immutable preference binding consumed by Assignment E (`ChatScreen`). */
@Immutable
data class ChatPreferenceBinding(
    val briefArtwork: BriefArtwork = BriefArtwork.SUNRISE,
    val reduceMotion: Boolean = false,
)

/** Immutable preference binding consumed by Assignment G (`TasksScreen` and `InAppAlertHost`). */
@Immutable
data class TasksPreferenceBinding(
    val inAppAlertsEnabled: Boolean = true,
    val reduceMotion: Boolean = false,
)

/**
 * Immutable preference state and callbacks exposed for Assignment K to wire E and G together
 * without coupling settings UI directly to Chat or Tasks composables.
 */
@Immutable
data class DevicePreferenceBindings(
    val preferences: DevicePreferences = DevicePreferences(),
    val onBriefArtworkChange: (BriefArtwork) -> Unit = {},
    val onReduceMotionChange: (Boolean) -> Unit = {},
    val onInAppAlertsEnabledChange: (Boolean) -> Unit = {},
) {
    val forChat: ChatPreferenceBinding
        get() = ChatPreferenceBinding(
            briefArtwork = preferences.briefArtwork,
            reduceMotion = preferences.reduceMotion,
        )

    val forTasks: TasksPreferenceBinding
        get() = TasksPreferenceBinding(
            inAppAlertsEnabled = preferences.inAppAlertsEnabled,
            reduceMotion = preferences.reduceMotion,
        )
}

/** Appearance settings and local device preferences. Changes apply live wherever collected. */
interface AppearanceRepository {
    val settings: Flow<AppearanceSettings>
    suspend fun setMode(mode: ThemeMode)
    suspend fun setColors(colors: ColorSource)
    suspend fun setPureBlack(enabled: Boolean)
    suspend fun setChatTextSize(size: ChatTextSize)

    val devicePreferences: Flow<DevicePreferences>
        get() = flowOf(DevicePreferences())

    suspend fun setBriefArtwork(artwork: BriefArtwork) {}
    suspend fun setReduceMotion(enabled: Boolean) {}
    suspend fun setInAppAlertsEnabled(enabled: Boolean) {}
}

class DataStoreAppearanceRepository(private val store: DataStore<Preferences>) : AppearanceRepository {
    // A read error (for example a corrupt file) falls back to the defaults instead of failing the app scope.
    private val safeData: Flow<Preferences> = store.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }

    override val settings: Flow<AppearanceSettings> = safeData
        .map(::parse)
        .distinctUntilChanged()

    override val devicePreferences: Flow<DevicePreferences> = safeData
        .map(::parseDevicePreferences)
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

    override suspend fun setBriefArtwork(artwork: BriefArtwork) {
        store.edit { it[BRIEF_ARTWORK] = artwork.name }
    }

    override suspend fun setReduceMotion(enabled: Boolean) {
        store.edit { it[REDUCE_MOTION] = enabled }
    }

    override suspend fun setInAppAlertsEnabled(enabled: Boolean) {
        store.edit { it[IN_APP_ALERTS_ENABLED] = enabled }
    }

    internal companion object {
        val MODE = stringPreferencesKey("appearance_mode_v1")
        val COLORS = stringPreferencesKey("appearance_colors_v1")
        val PURE_BLACK = booleanPreferencesKey("appearance_pure_black_v1")
        val CHAT_TEXT_SIZE = stringPreferencesKey("appearance_chat_text_size_v1")
        val BRIEF_ARTWORK = stringPreferencesKey("device_brief_artwork_v1")
        val REDUCE_MOTION = booleanPreferencesKey("device_reduce_motion_v1")
        val IN_APP_ALERTS_ENABLED = booleanPreferencesKey("device_in_app_alerts_enabled_v1")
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

        /** Unknown or removed values fall back to safe defaults instead of failing. */
        fun parseDevicePreferences(prefs: Preferences): DevicePreferences {
            val defaults = DevicePreferences()
            return DevicePreferences(
                briefArtwork = prefs[BRIEF_ARTWORK].toEnum(defaults.briefArtwork),
                reduceMotion = prefs[REDUCE_MOTION] ?: defaults.reduceMotion,
                inAppAlertsEnabled = prefs[IN_APP_ALERTS_ENABLED] ?: defaults.inAppAlertsEnabled,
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
class InMemoryAppearanceRepository(
    initial: AppearanceSettings = AppearanceSettings(),
    initialDevicePreferences: DevicePreferences = DevicePreferences(),
) : AppearanceRepository {
    private val state = MutableStateFlow(initial)
    private val deviceState = MutableStateFlow(initialDevicePreferences)
    override val settings: Flow<AppearanceSettings> = state
    override val devicePreferences: Flow<DevicePreferences> = deviceState

    override suspend fun setMode(mode: ThemeMode) = state.update { it.copy(mode = mode) }
    override suspend fun setColors(colors: ColorSource) = state.update { it.copy(colors = colors) }
    override suspend fun setPureBlack(enabled: Boolean) = state.update { it.copy(pureBlack = enabled) }
    override suspend fun setChatTextSize(size: ChatTextSize) = state.update { it.copy(chatTextSize = size) }
    override suspend fun setBriefArtwork(artwork: BriefArtwork) = deviceState.update { it.copy(briefArtwork = artwork) }
    override suspend fun setReduceMotion(enabled: Boolean) = deviceState.update { it.copy(reduceMotion = enabled) }
    override suspend fun setInAppAlertsEnabled(enabled: Boolean) =
        deviceState.update { it.copy(inAppAlertsEnabled = enabled) }
}
