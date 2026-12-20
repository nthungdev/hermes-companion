package com.hermes.watch

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Per-install secret that the tile and complication put in their launch intents.
 *
 * `MainActivity` is the exported launcher, so any app can start it with extras. A tile
 * `LaunchAction` is started by the system tile host, which cannot reach a non-exported activity,
 * so the app cannot simply hide the entry point. Instead, launch extras (start listening, send a
 * saved prompt) are honored only when they carry this token. Other apps never see it: it lives in
 * app-private storage, in the tile layout handed to the tile host, and in our own PendingIntent.
 */
class LaunchGuard(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val token: String by lazy {
        prefs.getString(KEY, null) ?: newToken().also { prefs.edit().putString(KEY, it).apply() }
    }

    fun isValid(candidate: String?): Boolean = matches(token, candidate)

    companion object {
        private const val PREFS = "hermes_launch_guard"
        private const val KEY = "token"

        fun matches(expected: String, candidate: String?): Boolean =
            candidate != null && MessageDigest.isEqual(expected.toByteArray(), candidate.toByteArray())

        private fun newToken(): String {
            val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
