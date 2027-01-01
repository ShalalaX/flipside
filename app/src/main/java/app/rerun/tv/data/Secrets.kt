package app.rerun.tv.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Protects sign-in tokens (AES-GCM with an Android Keystore key) and parental PINs
 * (salted PBKDF2-HMAC-SHA256 hashes that never need decrypting and survive Keystore resets).
 */
object Secrets {
    private const val ALIAS = "rerun-secrets"
    private const val PREFIX = "enc1:"
    private const val PIN_PREFIX = "pin1:"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val PBKDF2_ITERATIONS = 65_536
    private val rng = SecureRandom()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    /**
     * Encrypts [plain] under the device Keystore. If the Keystore is unavailable on a stripped-down
     * TV box, the value is kept inside private storage rather than signing the user out on every launch.
     */
    fun seal(plain: String): String {
        if (plain.isEmpty() || plain.startsWith(PREFIX) || plain.startsWith(PIN_PREFIX)) return plain
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
            PREFIX + Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    /**
     * Opens a sealed value. Values saved by older versions pass through unchanged. If a sealed value
     * can no longer be decrypted (e.g. Keystore wiped after an OS update), returns "" instead of
     * leaking raw ciphertext into HTTP headers or locking out parental controls forever.
     */
    fun open(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            if (raw.size <= 12) return ""
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
            String(cipher.doFinal(raw, 12, raw.size - 12))
        }.getOrDefault("")
    }

    fun isHashedPin(stored: String): Boolean = stored.startsWith(PIN_PREFIX)

    /** One-way salted PBKDF2-HMAC-SHA256 hash for parental PINs. */
    fun hashPin(pin: String): String {
        val salt = ByteArray(16).also(rng::nextBytes)
        val digest = pbkdf2(pin, salt)
        return "$PIN_PREFIX${salt.toHex()}:${digest.toHex()}"
    }

    /** Verifies [pin] in constant time against either a [PIN_PREFIX] hash or a legacy plain PIN. */
    fun verifyPin(pin: String, stored: String): Boolean {
        if (stored.isEmpty()) return false
        if (!stored.startsWith(PIN_PREFIX)) {
            return MessageDigest.isEqual(pin.toByteArray(Charsets.UTF_8), stored.toByteArray(Charsets.UTF_8))
        }
        val parts = stored.removePrefix(PIN_PREFIX).split(':')
        if (parts.size != 2) return false
        val salt = parts[0].fromHex() ?: return false
        val expected = parts[1].fromHex() ?: return false
        val actual = pbkdf2(pin, salt)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = buildString(size * 2) {
        for (b in this@toHex) {
            val v = b.toInt() and 0xFF
            append(HEX[v ushr 4])
            append(HEX[v and 0x0F])
        }
    }

    private fun String.fromHex(): ByteArray? {
        if (length % 2 != 0) return null
        val out = ByteArray(length / 2)
        for (i in out.indices) {
            val hi = Character.digit(this[i * 2], 16)
            val lo = Character.digit(this[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private const val HEX = "0123456789abcdef"
}
