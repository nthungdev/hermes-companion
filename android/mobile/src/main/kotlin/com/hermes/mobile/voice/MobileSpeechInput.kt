package com.hermes.mobile.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

enum class MobileSpeechErrorKind {
    NO_MATCH,
    PERMISSION,
    UNAVAILABLE,
    NETWORK,
    OTHER,
}

sealed interface MobileSpeechEvent {
    data object Ready : MobileSpeechEvent
    data class Partial(val text: String) : MobileSpeechEvent
    data class Final(val text: String) : MobileSpeechEvent
    data class Error(val kind: MobileSpeechErrorKind, val message: String) : MobileSpeechEvent
}

interface MobileSpeechInput {
    fun isAvailable(): Boolean
    fun hasSystemFallback(): Boolean
    fun listen(): Flow<MobileSpeechEvent>
    fun stopListening()
}

class AndroidMobileSpeechInput(private val context: Context) : MobileSpeechInput {
    private val appContext = context.applicationContext
    private var active: SpeechRecognizer? = null

    private fun onDeviceAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)

    override fun isAvailable(): Boolean =
        onDeviceAvailable() || SpeechRecognizer.isRecognitionAvailable(appContext)

    override fun hasSystemFallback(): Boolean =
        recognizerIntent(appContext).resolveActivity(appContext.packageManager) != null

    override fun listen(): Flow<MobileSpeechEvent> = callbackFlow {
        val recognizer = when {
            onDeviceAvailable() ->
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            SpeechRecognizer.isRecognitionAvailable(appContext) ->
                SpeechRecognizer.createSpeechRecognizer(appContext)
            else -> null
        }
        if (recognizer == null) {
            trySend(MobileSpeechEvent.Error(MobileSpeechErrorKind.UNAVAILABLE, "Speech recognition is unavailable on this device"))
            close()
            awaitClose { }
            return@callbackFlow
        }
        active = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                trySend(MobileSpeechEvent.Ready)
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                val kind = kindFor(error)
                trySend(MobileSpeechEvent.Error(kind, messageFor(kind, error)))
                close()
            }

            override fun onResults(results: Bundle?) {
                val text = results.firstResult()
                if (text.isNullOrBlank()) {
                    trySend(MobileSpeechEvent.Error(MobileSpeechErrorKind.NO_MATCH, "Didn't catch that"))
                } else {
                    trySend(MobileSpeechEvent.Final(text))
                }
                close()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults.firstResult()?.takeIf { it.isNotBlank() }?.let {
                    trySend(MobileSpeechEvent.Partial(it))
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        runCatching {
            recognizer.startListening(recognizerIntent(appContext))
        }.onFailure { err ->
            trySend(
                MobileSpeechEvent.Error(
                    MobileSpeechErrorKind.UNAVAILABLE,
                    err.message ?: "Could not start speech recognition",
                ),
            )
            close()
        }

        awaitClose {
            try {
                recognizer.cancel()
                recognizer.destroy()
            } catch (_: RuntimeException) {
                // Recognizer may already be torn down by the system service.
            }
            if (active === recognizer) active = null
        }
    }.flowOn(Dispatchers.Main.immediate)

    override fun stopListening() {
        val recognizer = active ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            recognizer.stopListening()
        } else {
            Handler(Looper.getMainLooper()).post { recognizer.stopListening() }
        }
    }

    companion object {
        fun recognizerIntent(context: Context, prompt: String? = "Speak your message"): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                if (prompt != null) putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            }

        private fun Bundle?.firstResult(): String? =
            this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

        internal fun kindFor(error: Int): MobileSpeechErrorKind = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            -> MobileSpeechErrorKind.NO_MATCH
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> MobileSpeechErrorKind.PERMISSION
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            -> MobileSpeechErrorKind.NETWORK
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            -> MobileSpeechErrorKind.UNAVAILABLE
            else -> MobileSpeechErrorKind.OTHER
        }

        internal fun messageFor(kind: MobileSpeechErrorKind, error: Int): String = when (kind) {
            MobileSpeechErrorKind.NO_MATCH -> "Didn't catch that. Try speaking again."
            MobileSpeechErrorKind.PERMISSION -> "Microphone permission is needed for voice input."
            MobileSpeechErrorKind.NETWORK -> "Speech service is offline."
            MobileSpeechErrorKind.UNAVAILABLE -> "Speech recognition is currently unavailable."
            MobileSpeechErrorKind.OTHER -> "Voice input failed ($error)."
        }
    }
}
