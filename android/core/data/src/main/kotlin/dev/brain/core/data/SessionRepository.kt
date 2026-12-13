package dev.brain.core.data

import android.os.Build
import dev.brain.core.model.Health
import dev.brain.core.network.BrainApiException
import dev.brain.core.network.BrainClient
import dev.brain.core.network.PairingLink
import dev.brain.core.security.Connection
import dev.brain.core.security.ConnectionStore
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

class NotConnectedException : IOException("This phone isn't paired with a brain yet.")

/** Who we are paired with, and a client for talking to it. */
@Singleton
class SessionRepository @Inject constructor(
    private val store: ConnectionStore,
    private val http: OkHttpClient,
) {
    val connection: StateFlow<Connection?> = store.connection

    @Volatile private var cached: Pair<Connection, BrainClient>? = null

    fun client(): BrainClient {
        val c = store.connection.value ?: throw NotConnectedException()
        cached?.let { (conn, client) -> if (conn == c) return client }
        return BrainClient(c.serverUrl, c.deviceKey, http).also { cached = c to it }
    }

    /** Check an address really is a brain before asking for a code. */
    suspend fun checkServer(rawUrl: String): Pair<String, Health> {
        val url = PairingLink.normalizeServerUrl(rawUrl)
            ?: throw IllegalArgumentException("Use the https address of your brain, like https://brain.your-tailnet.ts.net")
        val health = BrainClient(url, null, http).health()
        if (health.service != "obsidian-web-brain") throw IOException("That address answered, but it isn't a brain server.")
        if (!health.setupComplete) throw IOException("Finish setting up the brain in the web app first.")
        return url to health
    }

    suspend fun pair(rawUrl: String, code: String, deviceName: String = defaultDeviceName()): Connection {
        val (url, _) = checkServer(rawUrl)
        val clean = PairingLink.cleanCode(code) ?: throw IllegalArgumentException("The pairing code has 6 digits.")
        val result = BrainClient(url, null, http).finishPairing(clean, deviceName)
        val conn = Connection(
            serverUrl = url,
            deviceKey = result.key,
            deviceName = result.device.name,
            deviceId = result.device.id,
            scope = result.device.scope,
            pairedAt = System.currentTimeMillis(),
        )
        store.save(conn)
        return conn
    }

    /** Ask the server what this key may do now (it can be changed in the web app). */
    suspend fun refreshScope() {
        val me = client().me()
        store.updateScope(me.scope)
    }

    fun disconnect() {
        cached = null
        store.clear()
    }

    /** True when the server says the key no longer works (revoked in the web app). */
    fun isRevoked(e: Throwable) = e is BrainApiException && e.isAuth

    companion object {
        fun defaultDeviceName(): String {
            val model = Build.MODEL.orEmpty()
            val maker = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
            return if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model".trim().ifEmpty { "Android phone" }
        }
    }
}
