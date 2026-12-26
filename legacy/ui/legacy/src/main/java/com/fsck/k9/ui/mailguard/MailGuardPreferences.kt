package com.fsck.k9.ui.mailguard

import android.content.Context

/**
 * Persistent switches for the Mail Guard integration (Reader sanitizer + dashboard).
 */
class MailGuardPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var sanitizeInReader: Boolean
        get() = prefs.getBoolean(KEY_SANITIZE_READER, true)
        set(value) = prefs.edit().putBoolean(KEY_SANITIZE_READER, value).apply()

    var blockTrackingPixels: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_TRACKERS, true)
        set(value) = prefs.edit().putBoolean(KEY_BLOCK_TRACKERS, value).apply()

    var cssSandbox: Boolean
        get() = prefs.getBoolean(KEY_CSS_SANDBOX, true)
        set(value) = prefs.edit().putBoolean(KEY_CSS_SANDBOX, value).apply()

    var noiseReduction: Boolean
        get() = prefs.getBoolean(KEY_NOISE_REDUCTION, true)
        set(value) = prefs.edit().putBoolean(KEY_NOISE_REDUCTION, value).apply()

    var ewsEmail: String
        get() = prefs.getString(KEY_EWS_EMAIL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_EWS_EMAIL, value).apply()

    var ewsEndpoint: String
        get() = prefs.getString(KEY_EWS_ENDPOINT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_EWS_ENDPOINT, value).apply()

    fun signature(accountId: String): String =
        prefs.getString(KEY_SIGNATURE_PREFIX + accountId, "").orEmpty()

    fun saveSignature(accountId: String, text: String) {
        prefs.edit().putString(KEY_SIGNATURE_PREFIX + accountId, text).apply()
    }

    companion object {
        const val PREFS_NAME = "mail_guard_prefs"
        const val KEY_SANITIZE_READER = "sanitize_reader"
        const val KEY_BLOCK_TRACKERS = "block_trackers"
        const val KEY_CSS_SANDBOX = "css_sandbox"
        const val KEY_NOISE_REDUCTION = "noise_reduction"
        const val KEY_EWS_EMAIL = "ews_email"
        const val KEY_EWS_ENDPOINT = "ews_endpoint"
        const val KEY_SIGNATURE_PREFIX = "signature_"
    }
}