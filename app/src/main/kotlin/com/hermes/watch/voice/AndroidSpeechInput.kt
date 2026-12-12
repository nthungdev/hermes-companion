package com.hermes.watch.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

/**
 * [SpeechInput] backed by [SpeechRecognizer]. Prefers the on-device recognizer, then the default
 * recognition service. When neither exists, [isAvailable] is false and the UI falls back to
 * `RecognizerIntent.ACTION_RECOGNIZE_SPEECH`.
 */
class AndroidSpeechInput(private val context: Context) : SpeechInput {
    private var active: SpeechRecognizer? = null

    override fun isAvailable(): Boolean =
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context) || SpeechRecognizer.isRecognitionAvailable(context)

    override fun listen(): Flow<SpeechEvent> = callbackFlow {
        val recognizer = when {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context) -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> null
        }
        if (recognizer == null) {
            trySend(SpeechEvent.Error(SpeechErrorKind.UNAVAILABLE, "Speech recognition is unavailable"))
            close()
            awaitClose { }
            return@callbackFlow
        }
        active = recognizer
        val silence = SilenceDetector()
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                trySend(SpeechEvent.Ready)
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                trySend(SpeechEvent.Rms(rmsdB))
                if (silence.onRms(rmsdB, SystemClock.elapsedRealtime())) recognizer.stopListening()
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                trySend(SpeechEvent.Error(kindFor(error), messageFor(error)))
                close()
            }

            override fun onResults(results: Bundle?) {
                val text = results.firstResult()
                if (text.isNullOrBlank()) {
                    trySend(SpeechEvent.Error(SpeechErrorKind.NO_MATCH, "Didn't catch that"))
                } else {
                    trySend(SpeechEvent.Final(text))
                }
                close()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults.firstResult()?.takeIf { it.isNotBlank() }?.let { trySend(SpeechEvent.Partial(it)) }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer.startListening(recognizerIntent(context))
        awaitClose {
            recognizer.cancel()
            recognizer.destroy()
            if (active === recognizer) active = null
        }
    }.flowOn(Dispatchers.Main.immediate)

    override fun finishNow() {
        active?.stopListening()
    }

    companion object {
        fun recognizerIntent(context: Context, prompt: String? = null): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
                if (prompt != null) putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            }

        private fun Bundle?.firstResult(): String? =
            this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

        internal fun kindFor(error: Int): SpeechErrorKind = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechErrorKind.NO_MATCH
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechErrorKind.PERMISSION
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            -> SpeechErrorKind.NETWORK
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            -> SpeechErrorKind.UNAVAILABLE
            else -> SpeechErrorKind.OTHER
        }

        private fun messageFor(error: Int): String = when (kindFor(error)) {
            SpeechErrorKind.NO_MATCH -> "Didn't catch that"
            SpeechErrorKind.PERMISSION -> "Microphone permission needed"
            SpeechErrorKind.NETWORK -> "Speech service is offline"
            SpeechErrorKind.UNAVAILABLE -> "On-watch recognizer unavailable"
            SpeechErrorKind.OTHER -> "Speech recognition failed ($error)"
        }
    }
}
