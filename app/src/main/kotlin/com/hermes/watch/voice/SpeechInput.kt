package com.hermes.watch.voice

import kotlinx.coroutines.flow.Flow

enum class SpeechErrorKind {
    /** Nothing was recognized, or the user stayed silent. */
    NO_MATCH,

    /** RECORD_AUDIO is missing. */
    PERMISSION,

    /** The recognizer cannot run here (no service, language pack missing): use the system activity. */
    UNAVAILABLE,

    NETWORK,
    OTHER,
}

sealed interface SpeechEvent {
    data object Ready : SpeechEvent
    data class Partial(val text: String) : SpeechEvent
    /** Input level in dB as reported by `RecognitionListener.onRmsChanged` (roughly -2 to 10). */
    data class Rms(val db: Float) : SpeechEvent
    data class Final(val text: String) : SpeechEvent
    data class Error(val kind: SpeechErrorKind, val message: String) : SpeechEvent
}

/** Speech-to-text source. Collecting [listen] starts one recognition; cancelling the collection stops it. */
interface SpeechInput {
    /** False when no in-app recognizer exists, so callers should launch the system recognizer activity. */
    fun isAvailable(): Boolean

    /** Emits events for one utterance and completes after [SpeechEvent.Final] or [SpeechEvent.Error]. */
    fun listen(): Flow<SpeechEvent>

    /** Stops capturing now and submits what was heard so far. */
    fun finishNow()
}

/**
 * Ends an utterance after a stretch of quiet that follows real speech.
 *
 * Feed it every RMS sample. It returns true once, when speech was heard and the level then stayed
 * below [silenceDb] for [silenceMs].
 */
class SilenceDetector(
    private val speechDb: Float = 4f,
    private val silenceDb: Float = 2f,
    private val silenceMs: Long = 1_500L,
) {
    private var heardSpeech = false
    private var quietSince: Long? = null
    private var fired = false

    fun onRms(db: Float, nowMs: Long): Boolean {
        if (fired) return false
        if (db >= speechDb) {
            heardSpeech = true
            quietSince = null
            return false
        }
        if (!heardSpeech) return false
        if (db < silenceDb) {
            val start = quietSince ?: nowMs.also { quietSince = it }
            if (nowMs - start >= silenceMs) {
                fired = true
                return true
            }
        } else {
            quietSince = null
        }
        return false
    }

    fun reset() {
        heardSpeech = false
        quietSince = null
        fired = false
    }
}
