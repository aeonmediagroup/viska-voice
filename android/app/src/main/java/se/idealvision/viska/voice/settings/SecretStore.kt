package se.idealvision.viska.voice.settings

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretStore {
    fun get(): String?
    fun set(value: String)
    fun clear()
}

/** Encrypts and decrypts one blob. [open] throws when the data is damaged or the key is gone. */
interface SealedBox {
    fun seal(plain: ByteArray): ByteArray
    fun open(blob: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a key that never leaves AndroidKeyStore (one key per [alias], created on first use).
 * Shared by [KeystoreSecretStore] (the Ollama key) and the recent-segments store.
 */
class KeystoreAesGcm(private val alias: String) : SealedBox {
    class Encrypted(val iv: ByteArray, val ciphertext: ByteArray)

    private val key: SecretKey get() {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    fun encrypt(plain: ByteArray): Encrypted {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return Encrypted(cipher.iv, cipher.doFinal(plain))
    }

    fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        return cipher.doFinal(ciphertext)
    }

    /** Blob layout: one byte IV length, the IV, then the authenticated ciphertext. */
    override fun seal(plain: ByteArray): ByteArray {
        val e = encrypt(plain)
        return byteArrayOf(e.iv.size.toByte()) + e.iv + e.ciphertext
    }

    override fun open(blob: ByteArray): ByteArray {
        val n = blob[0].toInt() and 0xFF
        require(n in 1..32 && blob.size > 1 + n)
        return decrypt(blob.copyOfRange(1, 1 + n), blob.copyOfRange(1 + n, blob.size))
    }
}

/** Key material remains inside AndroidKeyStore; preferences hold only IV and authenticated ciphertext. */
class KeystoreSecretStore(private val prefs: SharedPreferences) : SecretStore {
    private val aes = KeystoreAesGcm("viska_ollama_cloud")
    override fun set(value: String) {
        val e = aes.encrypt(value.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("ollama_key_iv", Base64.encodeToString(e.iv, Base64.NO_WRAP))
            .putString("ollama_key_cipher", Base64.encodeToString(e.ciphertext, Base64.NO_WRAP)).apply()
    }
    override fun get(): String? {
        val iv = prefs.getString("ollama_key_iv", null) ?: return null
        val ciphertext = prefs.getString("ollama_key_cipher", null) ?: return null
        return try {
            String(aes.decrypt(Base64.decode(iv, Base64.NO_WRAP), Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }
    override fun clear() { prefs.edit().remove("ollama_key_iv").remove("ollama_key_cipher").apply() }
}
