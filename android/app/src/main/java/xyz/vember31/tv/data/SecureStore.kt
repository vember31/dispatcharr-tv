package xyz.vember31.tv.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class StoredProfile(
    val sub: String,
    val displayName: String = "Viewer",
    val username: String = "",
    val email: String = "",
    val groups: List<String> = emptyList(),
    val isAdmin: Boolean = false,
    val accessToken: String = "",
    val refreshToken: String = "",
    val idToken: String = "",
    val accessExpiresAtMs: Long = 0,
    val addedAtMs: Long = 0,
    val lastUsedAtMs: Long = 0,
    val colorIndex: Int = 0,
) {
    val needsLogin: Boolean get() = refreshToken.isBlank()
    val initials: String
        get() {
            val source = displayName.trim().ifEmpty { username.ifEmpty { "?" } }
            val parts = source.split(" ").filter { it.isNotBlank() }
            return when {
                parts.size >= 2 -> (parts[0].take(1) + parts[1].take(1)).uppercase()
                else -> source.take(2).uppercase()
            }
        }
}

@Serializable
data class StoredSessions(
    val profiles: List<StoredProfile> = emptyList(),
    val activeSub: String? = null,
)

/**
 * Encrypts the OIDC session blob with an AES-256-GCM key that lives in the
 * Android Keystore and never leaves it. Only ciphertext is written to shared
 * preferences; there is intentionally no plaintext fallback.
 */
class SecureStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("secure_sessions", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Synchronized
    fun load(): StoredSessions {
        val payload = prefs.getString(KEY_SESSIONS, null) ?: return StoredSessions()
        return try {
            val plain = decrypt(payload)
            if (plain.isBlank()) StoredSessions() else json.decodeFromString(StoredSessions.serializer(), plain)
        } catch (_: Exception) {
            StoredSessions()
        }
    }

    @Synchronized
    fun save(sessions: StoredSessions) {
        val plain = json.encodeToString(StoredSessions.serializer(), sessions)
        prefs.edit().putString(KEY_SESSIONS, encrypt(plain)).apply()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ct, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(payload: String): String {
        val parts = payload.split(":", limit = 2)
        if (parts.size != 2) throw IllegalStateException("malformed session payload")
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "dispatch_tv_session_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SESSIONS = "sessions"
    }
}
