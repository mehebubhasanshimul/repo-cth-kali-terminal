package com.cyberteamhelp.kaliterminal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local KeX credential for the "no password" button.
 *
 * v1.7.0: the user chose the fixed default password "Kali36". The app
 * sets/syncs it into KeX automatically on every connect and restarts KeX
 * so the running VNC server actually uses it (changing the passwd file
 * alone does not affect an already-running server — that was the
 * "code 1" password-mismatch bug). It is still stored encrypted with an
 * Android Keystore AES-256-GCM key in app-private preferences, never
 * returned to JavaScript and never logged. KeX only listens on
 * 127.0.0.1, so this known default is reachable only from this phone.
 */
object LocalKexCredential {
    data class Credential(val password: String, val syncId: String)

    private const val PREFS = "cth_local_kex"
    private const val KEY_ALIAS = "cth_kex_local_aes_gcm"
    private const val KEY_IV = "iv"
    private const val KEY_CIPHER = "cipher"
    const val DEFAULT_PASSWORD = "Kali36"

    @Synchronized
    fun getOrCreate(context: Context): Credential {
        val existing = load(context)
        if (existing != null && existing.password == DEFAULT_PASSWORD) return existing
        // Migrate any older random credential to the Kali36 default; the
        // fresh sync id marks that KeX must be re-synced (callers always
        // sync + restart KeX anyway).
        val created = generate()
        save(context, created)
        return created
    }

    /** Replace the local credential. Caller must re-sync KeX afterwards. */
    @Synchronized
    fun reset(context: Context): Credential {
        val created = generate()
        save(context, created)
        return created
    }

    @Synchronized
    fun load(context: Context): Credential? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val iv64 = prefs.getString(KEY_IV, null) ?: return null
        val cipher64 = prefs.getString(KEY_CIPHER, null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, Base64.decode(iv64, Base64.NO_WRAP))
            )
            val plain = cipher.doFinal(Base64.decode(cipher64, Base64.NO_WRAP))
            val json = JSONObject(String(plain, Charsets.UTF_8))
            val password = json.optString("password")
            val syncId = json.optString("syncId")
            if (password.matches(Regex("[A-Za-z0-9]{6,8}")) &&
                syncId.matches(Regex("[a-f0-9]{32}"))
            ) Credential(password, syncId) else null
        } catch (_: Exception) {
            // Corrupt/key-invalidated state: caller creates a fresh local
            // credential and re-syncs KeX instead of crashing or leaking.
            null
        }
    }

    private fun generate(): Credential {
        val random = SecureRandom()
        val password = DEFAULT_PASSWORD
        val syncBytes = ByteArray(16).also { random.nextBytes(it) }
        val syncId = syncBytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return Credential(password, syncId)
    }

    private fun save(context: Context, credential: Credential) {
        val plain = JSONObject()
            .put("password", credential.password)
            .put("syncId", credential.syncId)
            .toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(plain)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_CIPHER, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
