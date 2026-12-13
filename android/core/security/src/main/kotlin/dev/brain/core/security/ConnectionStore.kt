package dev.brain.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.brain.core.model.Scope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** The server this phone is paired with, and the key it was given. */
@Serializable
data class Connection(
    val serverUrl: String,
    val deviceKey: String,
    val deviceName: String,
    val deviceId: String,
    val scope: Scope,
    val pairedAt: Long,
)

/**
 * Keeps the connection on the phone. The device key is encrypted with an AES key that
 * lives in the Android Keystore and never leaves it, so the stored file is useless on
 * its own. The app is also excluded from backups (see the app manifest).
 */
@Singleton
class ConnectionStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("brain_connection", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(load())

    val connection: StateFlow<Connection?> = state.asStateFlow()

    fun save(c: Connection) {
        val blob = encrypt(json.encodeToString(Connection.serializer(), c))
        prefs.edit().putString(KEY_BLOB, blob).apply()
        state.value = c
    }

    fun updateScope(scope: Scope) {
        state.value?.let { save(it.copy(scope = scope)) }
    }

    /** Forget the server and key. The key should also be revoked in the web app. */
    fun clear() {
        prefs.edit().remove(KEY_BLOB).apply()
        state.value = null
    }

    private fun load(): Connection? = runCatching {
        val blob = prefs.getString(KEY_BLOB, null) ?: return null
        json.decodeFromString(Connection.serializer(), decrypt(blob))
    }.getOrNull()

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val bytes = Base64.decode(blob, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, IV_LEN))
        return String(cipher.doFinal(bytes, IV_LEN, bytes.size - IV_LEN), Charsets.UTF_8)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "brain_connection_key"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_LEN = 12
        const val KEY_BLOB = "connection"
    }
}
