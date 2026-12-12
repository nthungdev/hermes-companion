package com.hermes.watch.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * [SpeechOutput] over [TextToSpeech] with transient audio focus.
 *
 * Losing focus (a phone call, an alarm, another app's audio) stops playback but keeps the queue,
 * and [state] becomes [SpeechOutputState.INTERRUPTED] so the UI can offer "Resume". All mutable
 * state is touched on the main thread only.
 */
class AndroidSpeechOutput(context: Context) : SpeechOutput {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val ready = CompletableDeferred<Boolean>()
    private val queue = ArrayDeque<Utterance>()
    private var nextId = 0L
    private var speed = 1.0f
    private var voiceName: String? = null
    private var hasFocus = false

    private val _state = MutableStateFlow(SpeechOutputState.IDLE)
    override val state: StateFlow<SpeechOutputState> = _state.asStateFlow()

    private data class Utterance(val id: String, val text: String)

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener({ change -> onFocusChange(change) }, main)
        .build()

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        main.post {
            val ok = status == TextToSpeech.SUCCESS
            if (ok) applyVoiceSettings()
            ready.complete(ok)
            if (ok && _state.value == SpeechOutputState.SPEAKING) speakQueue()
        }
    }.apply {
        setAudioAttributes(attributes)
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                main.post { onUtteranceFinished(utteranceId) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post { onUtteranceFinished(utteranceId) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                main.post { onUtteranceFinished(utteranceId) }
            }
        })
    }

    override fun speak(text: String) = onMain {
        if (text.isBlank()) return@onMain
        val utterance = Utterance("u${nextId++}", text)
        queue.addLast(utterance)
        when (_state.value) {
            SpeechOutputState.INTERRUPTED -> Unit
            SpeechOutputState.SPEAKING -> if (ready.isReadyOk()) enqueue(utterance)
            SpeechOutputState.IDLE -> {
                if (!requestFocus()) {
                    _state.value = SpeechOutputState.INTERRUPTED
                    return@onMain
                }
                _state.value = SpeechOutputState.SPEAKING
                if (ready.isReadyOk()) enqueue(utterance)
            }
        }
    }

    override fun stop() = onMain {
        queue.clear()
        tts.stop()
        abandonFocus()
        _state.value = SpeechOutputState.IDLE
    }

    override fun resume() = onMain {
        if (queue.isEmpty()) {
            _state.value = SpeechOutputState.IDLE
            return@onMain
        }
        if (!requestFocus()) return@onMain
        _state.value = SpeechOutputState.SPEAKING
        if (ready.isReadyOk()) speakQueue()
    }

    override fun setSpeed(speed: Float) = onMain {
        this.speed = speed
        if (ready.isReadyOk()) tts.setSpeechRate(speed)
    }

    override fun setVoice(name: String?) = onMain {
        voiceName = name
        if (ready.isReadyOk()) applyVoiceSettings()
    }

    override suspend fun voices(): List<VoiceOption> {
        val ok = withTimeoutOrNull(3_000L) { ready.await() } ?: false
        if (!ok) return emptyList()
        val all = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
        val language = Locale.getDefault().language
        val preferred = all.filter { it.locale.language == language }.ifEmpty { all.toList() }
        return preferred
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
            .take(24)
            .map { voice ->
                val where = if (voice.isNetworkConnectionRequired) "network" else "on watch"
                VoiceOption(voice.name, "${voice.locale.displayName} ($where)")
            }
    }

    private fun applyVoiceSettings() {
        tts.setSpeechRate(speed)
        val name = voiceName
        if (name != null) {
            runCatching { tts.voices?.firstOrNull { it.name == name } }.getOrNull()?.let { tts.voice = it }
        } else {
            runCatching { tts.defaultVoice }.getOrNull()?.let { tts.voice = it }
        }
    }

    private fun speakQueue() {
        tts.stop()
        queue.forEach { enqueue(it) }
    }

    private fun enqueue(utterance: Utterance) {
        tts.speak(utterance.text, TextToSpeech.QUEUE_ADD, null, utterance.id)
    }

    private fun onUtteranceFinished(id: String?) {
        if (_state.value != SpeechOutputState.SPEAKING) return
        if (queue.firstOrNull()?.id == id) queue.removeFirst() else queue.removeAll { it.id == id }
        if (queue.isEmpty()) {
            abandonFocus()
            _state.value = SpeechOutputState.IDLE
        }
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasFocus = false
                if (_state.value == SpeechOutputState.SPEAKING) {
                    tts.stop()
                    _state.value = SpeechOutputState.INTERRUPTED
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> hasFocus = true
        }
    }

    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        hasFocus = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun abandonFocus() {
        if (hasFocus) audioManager.abandonAudioFocusRequest(focusRequest)
        hasFocus = false
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun CompletableDeferred<Boolean>.isReadyOk(): Boolean = isCompleted && getCompleted()

    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }
}
