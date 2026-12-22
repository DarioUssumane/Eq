package com.example.updater

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.Immutable
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Immutable
data class UpdateSourceConfig(
    val repo: String = "",
    val token: String = "",
) {
    val isConfigured: Boolean
        get() = REPO_REGEX.matches(repo.trim())

    val owner: String get() = repo.trim().substringBefore('/')
    val repoName: String get() = repo.trim().substringAfter('/')

    companion object {
        val REPO_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    }
}

/**
 * Stores the update repository and optional read-only GitHub token (only needed for private repos).
 * Tokens are encrypted via Android Keystore (AES-256-GCM) and excluded from Android backups.
 */
class UpdaterStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): UpdateSourceConfig {
        val repo = prefs.getString(KEY_REPO, "").orEmpty()
        val encrypted = prefs.getString(KEY_TOKEN_ENC, null)
        val token = if (!encrypted.isNullOrBlank()) decrypt(encrypted).orEmpty() else ""
        return UpdateSourceConfig(repo = repo, token = token)
    }

    fun save(config: UpdateSourceConfig) {
        val cleanToken = config.token.trim()
        val encrypted = if (cleanToken.isNotEmpty()) encrypt(cleanToken) else null
        prefs.edit()
            .putString(KEY_REPO, config.repo.trim())
            .apply {
                if (encrypted != null) {
                    putString(KEY_TOKEN_ENC, encrypted)
                } else {
                    remove(KEY_TOKEN_ENC)
                }
            }
            .commit()
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ciphertext.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ciphertext, 0, packed, 1 + iv.size, ciphertext.size)
        Base64.encodeToString(packed, Base64.NO_WRAP)
    }.getOrNull()

    private fun decrypt(encoded: String): String? = runCatching {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        if (packed.size < 2) return null
        val ivLen = packed[0].toInt() and 0xFF
        if (ivLen <= 0 || packed.size <= 1 + ivLen) return null
        val iv = packed.copyOfRange(1, 1 + ivLen)
        val ciphertext = packed.copyOfRange(1 + ivLen, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "app_updater_secrets"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "equalizer_updater_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_REPO = "repo"
        private const val KEY_TOKEN_ENC = "token_enc"
    }
}
