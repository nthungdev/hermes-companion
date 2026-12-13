package com.hermes.watch.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat

/** Short audio cues around listening and approvals. */
interface Earcons {
    fun listenStart()
    fun listenEnd()
    fun approval()
    fun error()
}

interface Haptics {
    fun approvalArrived()
    fun tick()
}

fun interface MicPermission {
    fun isGranted(): Boolean
}

class ToneEarcons : Earcons {
    private val generator: ToneGenerator? by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70) }.getOrNull()
    }

    override fun listenStart() = play(ToneGenerator.TONE_PROP_BEEP, 120)
    override fun listenEnd() = play(ToneGenerator.TONE_PROP_ACK, 120)
    override fun approval() = play(ToneGenerator.TONE_PROP_BEEP2, 200)
    override fun error() = play(ToneGenerator.TONE_PROP_NACK, 200)

    private fun play(tone: Int, durationMs: Int) {
        runCatching { generator?.startTone(tone, durationMs) }
    }
}

class VibratorHaptics(context: Context) : Haptics {
    private val vibrator: Vibrator? =
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator

    override fun approvalArrived() = vibrate(VibrationEffect.EFFECT_DOUBLE_CLICK)
    override fun tick() = vibrate(VibrationEffect.EFFECT_TICK)

    private fun vibrate(effect: Int) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        runCatching { v.vibrate(VibrationEffect.createPredefined(effect)) }
    }
}

class AndroidMicPermission(private val context: Context) : MicPermission {
    override fun isGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
}

/** Maps a short spoken answer to an approval decision. Negative words win over positive ones. */
object ApprovalVoiceParser {
    enum class Answer { ALLOW_ONCE, ALWAYS_ALLOW, DECLINE }

    private val negative = setOf("no", "nope", "nah", "decline", "deny", "reject", "don't", "dont", "stop", "cancel", "never")
    private val always = setOf("always")
    private val positive = setOf("yes", "yeah", "yep", "yup", "allow", "approve", "approved", "ok", "okay", "sure", "go", "proceed", "once")

    fun parse(text: String): Answer? {
        val words = text.lowercase().split(Regex("""[^a-z']+""")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        if (words.any { it in negative }) return Answer.DECLINE
        if (words.any { it in always }) return Answer.ALWAYS_ALLOW
        if (words.any { it in positive }) return Answer.ALLOW_ONCE
        return null
    }
}
