package com.example.gripai

import android.content.Context

/**
 * Device-local storage for an optional Bearer token used to authenticate against
 * a private Phase A self-hosted model serving gateway (e.g. vLLM / Ollama proxy).
 * Stored strictly on-device in MODE_PRIVATE SharedPreferences and never synced to Firestore.
 */
class LocalModelTokenStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "grip_self_hosted_credentials",
        Context.MODE_PRIVATE
    )

    fun getBearerToken(): String = prefs.getString(KEY_BEARER_TOKEN, "").orEmpty().trim()

    fun saveBearerToken(token: String) {
        val cleaned = token.trim()
        if (cleaned.isEmpty()) {
            prefs.edit().remove(KEY_BEARER_TOKEN).apply()
        } else {
            prefs.edit().putString(KEY_BEARER_TOKEN, cleaned).apply()
        }
    }

    companion object {
        private const val KEY_BEARER_TOKEN = "self_hosted_bearer_token"
    }
}
