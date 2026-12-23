package de.fgna.androidllmservice

import android.content.Context
import java.security.SecureRandom

/** Persists the owner's API choices. The bearer token is encrypted with the Android Keystore. */
internal class LocalApiStore(
    context: Context,
    private val encrypt: (String) -> String = LanTokenCipher::encrypt,
    private val decrypt: (String) -> String = LanTokenCipher::decrypt,
) {
    private val preferences = context.getSharedPreferences("local-api", Context.MODE_PRIVATE)

    fun load(): LocalApiConfig = LocalApiConfig(
        enabled = preferences.getBoolean(KEY_ENABLED, false),
        bindAddress = if (preferences.getBoolean(KEY_LAN, false)) LocalApiConfig.LAN_BIND_ADDRESS
            else LocalApiConfig.DEFAULT_BIND_ADDRESS,
        port = preferences.getInt(KEY_PORT, LocalApiConfig.DEFAULT_PORT),
        authToken = preferences.getString(KEY_TOKEN, null)?.let { runCatching { decrypt(it) }.getOrNull() }.orEmpty(),
    )

    fun setEnabled(enabled: Boolean) {
        if (enabled && load().authToken.isBlank()) rotateToken()
        preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun setLanExposed(exposed: Boolean) = preferences.edit().putBoolean(KEY_LAN, exposed).apply()

    fun setPort(port: Int) {
        require(port in 1024..65535) { "Port must be between 1024 and 65535." }
        preferences.edit().putInt(KEY_PORT, port).apply()
    }

    fun rotateToken(): String {
        val token = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        preferences.edit().putString(KEY_TOKEN, encrypt(token)).apply()
        return token
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_LAN = "lan"
        const val KEY_PORT = "port"
        const val KEY_TOKEN = "encrypted-token"
    }
}
