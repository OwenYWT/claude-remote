package com.clauderemote.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Securely stores the JWT token and server URL using EncryptedSharedPreferences.
 * Falls back to plain SharedPreferences if keystore is corrupted (e.g. backup restore).
 */
class TokenStore(context: Context) {
    private val prefs: SharedPreferences

    init {
        prefs = try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "claude_remote_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            // Keystore corrupted (backup restore, OS upgrade, etc.) — wipe and retry once
            android.util.Log.w("TokenStore", "EncryptedSharedPreferences failed, resetting", e)
            try {
                context.getSharedPreferences("claude_remote_prefs", Context.MODE_PRIVATE)
                    .edit().clear().apply()
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    "claude_remote_prefs",
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e2: Exception) {
                // Last resort: use plain SharedPreferences
                android.util.Log.e("TokenStore", "Falling back to plain SharedPreferences", e2)
                context.getSharedPreferences("claude_remote_prefs_fallback", Context.MODE_PRIVATE)
            }
        }
    }

    var token: String?
        get() = prefs.getString(KEY_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    var serverUrl: String?
        get() = prefs.getString(KEY_SERVER_URL, null)
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value).apply()

    var deviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, null) ?: android.os.Build.MODEL
        set(value) = prefs.edit().putString(KEY_DEVICE_NAME, value).apply()

    var currentSessionId: String?
        get() = prefs.getString(KEY_CURRENT_SESSION_ID, null)
        set(value) = prefs.edit().putString(KEY_CURRENT_SESSION_ID, value).apply()

    var pushToken: String?
        get() = prefs.getString(KEY_PUSH_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_PUSH_TOKEN, value).apply()

    var pushConfigured: Boolean
        get() = prefs.getBoolean(KEY_PUSH_CONFIGURED, false)
        set(value) = prefs.edit().putBoolean(KEY_PUSH_CONFIGURED, value).apply()

    val isPaired: Boolean
        get() = token != null && serverUrl != null

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_TOKEN = "jwt_token"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_CURRENT_SESSION_ID = "current_session_id"
        private const val KEY_PUSH_TOKEN = "push_token"
        private const val KEY_PUSH_CONFIGURED = "push_configured"
    }
}
