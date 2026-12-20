package com.hermes.mobile.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.hermes.mobile.ui.markdown.MarkdownPlainText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface ReadAloudState {
    data object Idle : ReadAloudState
    data class Speaking(val messageId: String) : ReadAloudState
}

interface MobileSpeechOutput {
    val state: StateFlow<ReadAloudState>
    fun speak(messageId: String, markdownText: String)
    fun stop()
    fun shutdown()
}

class AndroidMobileSpeechOutput(context: Context) : MobileSpeechOutput {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    private val _state = MutableStateFlow<ReadAloudState>(ReadAloudState.Idle)
    override val state: StateFlow<ReadAloudState> = _state.asStateFlow()

    private var ready: Boolean? = null
    private var nextUtteranceId = 0L
    private var activeMessageId: String? = null
    private val pendingUtteranceIds = mutableSetOf<String>()
    private var pendingStart: Pair<String, List<String>>? = null
    private var hasFocus = false
    private var shutDown = false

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
            if (shutDown) return@post
            val ok = status == TextToSpeech.SUCCESS
            ready = ok
            val queued = pendingStart
            pendingStart = null
            if (ok && queued != null && activeMessageId == queued.first) {
                enqueueAll(queued.second)
            } else if (!ok) {
                activeMessageId = null
                pendingUtteranceIds.clear()
                abandonFocus()
                _state.value = ReadAloudState.Idle
            }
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

    override fun speak(messageId: String, markdownText: String) = onMain {
        if (shutDown) return@onMain
        val plainText = MarkdownPlainText.strip(markdownText)
        if (plainText.isBlank()) {
            stopInternal()
            return@onMain
        }
        val chunks = chunkForTts(plainText)
        if (chunks.isEmpty()) {
            stopInternal()
            return@onMain
        }
        stopInternal()
        if (ready == false) return@onMain
        if (!requestFocus()) return@onMain

        activeMessageId = messageId
        _state.value = ReadAloudState.Speaking(messageId)
        if (ready == true) {
            enqueueAll(chunks)
        } else {
            pendingStart = messageId to chunks
        }
    }

    override fun stop() = onMain {
        stopInternal()
    }

    override fun shutdown() = onMain {
        if (shutDown) return@onMain
        shutDown = true
        stopInternal()
        try {
            tts.shutdown()
        } catch (_: RuntimeException) {
            // Ignore shutdown errors if the TTS engine is already unbound.
        }
    }

    private fun stopInternal() {
        pendingStart = null
        activeMessageId = null
        pendingUtteranceIds.clear()
        try {
            tts.stop()
        } catch (_: RuntimeException) {
            // Ignore stop errors if TTS initialization failed.
        }
        abandonFocus()
        _state.value = ReadAloudState.Idle
    }

    private fun enqueueAll(chunks: List<String>) {
        pendingUtteranceIds.clear()
        chunks.forEachIndexed { index, chunk ->
            val id = "mobile-tts-${++nextUtteranceId}"
            pendingUtteranceIds += id
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val result = tts.speak(chunk, queueMode, null, id)
            if (result == TextToSpeech.ERROR) {
                pendingUtteranceIds.remove(id)
            }
        }
        if (pendingUtteranceIds.isEmpty()) {
            stopInternal()
        }
    }

    private fun onUtteranceFinished(utteranceId: String?) {
        if (utteranceId == null || !pendingUtteranceIds.remove(utteranceId)) return
        if (pendingUtteranceIds.isEmpty()) {
            activeMessageId = null
            abandonFocus()
            _state.value = ReadAloudState.Idle
        }
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasFocus = false
                stopInternal()
            }
            AudioManager.AUDIOFOCUS_GAIN -> hasFocus = true
        }
    }

    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        val manager = audioManager ?: return true
        hasFocus = manager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun abandonFocus() {
        if (hasFocus) {
            audioManager?.abandonAudioFocusRequest(focusRequest)
        }
        hasFocus = false
    }

    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }

    internal companion object {
        private const val MAX_CHUNK_CHARS = 3500

        fun chunkForTts(text: String, maxChars: Int = MAX_CHUNK_CHARS): List<String> {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return emptyList()
            if (trimmed.length <= maxChars) return listOf(trimmed)
            val chunks = mutableListOf<String>()
            var start = 0
            while (start < trimmed.length) {
                val endLimit = (start + maxChars).coerceAtMost(trimmed.length)
                if (endLimit == trimmed.length) {
                    chunks += trimmed.substring(start).trim()
                    break
                }
                val splitAt = findSplitPoint(trimmed, start, endLimit)
                val piece = trimmed.substring(start, splitAt).trim()
                if (piece.isNotEmpty()) chunks += piece
                start = splitAt
                while (start < trimmed.length && trimmed[start].isWhitespace()) start++
            }
            return chunks.filter { it.isNotBlank() }
        }

        private fun findSplitPoint(text: String, start: Int, endLimit: Int): Int {
            val minSplit = start + (endLimit - start) / 2
            val newline = text.lastIndexOf('\n', endLimit - 1)
            if (newline >= minSplit) return newline + 1
            for (i in (endLimit - 1) downTo minSplit) {
                val c = text[i]
                if ((c == '.' || c == '!' || c == '?') && i + 1 < text.length && text[i + 1].isWhitespace()) {
                    return i + 1
                }
            }
            val space = text.lastIndexOf(' ', endLimit - 1)
            if (space >= minSplit) return space + 1
            return if (text[endLimit - 1].isHighSurrogate() && endLimit - 1 > start) endLimit - 1 else endLimit
        }
    }
}
