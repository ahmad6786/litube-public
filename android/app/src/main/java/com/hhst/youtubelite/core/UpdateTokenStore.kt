package com.hhst.youtubelite.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The GitHub token the in-app update check uses (mod.28).
 *
 * It exists only on the phone: an app-private preference holding the
 * token encrypted with an AES-256/GCM key that lives in the Android
 * Keystore and never leaves the device. The token is never put in the
 * APK, a settings backup or the logs. On the rare phone whose Keystore
 * refuses the key, it falls back to plain app-private storage so the
 * update check still works (the same fallback the other apps use).
 */
object UpdateTokenStore {
    private const val PREFS = "update_token"
    private const val KEY_TOKEN = "github_token"
    private const val KEY_PLAIN = "github_token_plain"
    private const val ALIAS = "litube_update_token"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    /** The stored token, or null when none is saved (or it cannot be read). */
    fun token(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_TOKEN, null)
        if (!stored.isNullOrBlank()) {
            val decrypted = runCatching { decrypt(stored) }.getOrNull()
            if (!decrypted.isNullOrBlank()) return decrypted
        }
        return prefs.getString(KEY_PLAIN, null)?.takeIf { it.isNotBlank() }
    }

    fun has(context: Context): Boolean = !token(context).isNullOrBlank()

    fun save(context: Context, token: String) {
        val value = token.trim()
        if (value.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = runCatching { encrypt(value) }.getOrNull()
        prefs.edit().apply {
            if (encrypted != null) {
                putString(KEY_TOKEN, encrypted)
                remove(KEY_PLAIN)
            } else {
                putString(KEY_PLAIN, value)
                remove(KEY_TOKEN)
            }
        }.apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_TOKEN).remove(KEY_PLAIN).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        return generator.generateKey()
    }

    /** IV length + IV + ciphertext, base64. The IV travels with the value. */
    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + body.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(body, 0, packed, 1 + iv.size, body.size)
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decrypt(packed: String): String? {
        val bytes = Base64.decode(packed, Base64.NO_WRAP)
        if (bytes.size < 2) return null
        val ivSize = bytes[0].toInt()
        if (ivSize <= 0 || bytes.size <= 1 + ivSize) return null
        val iv = bytes.copyOfRange(1, 1 + ivSize)
        val body = bytes.copyOfRange(1 + ivSize, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }
}
