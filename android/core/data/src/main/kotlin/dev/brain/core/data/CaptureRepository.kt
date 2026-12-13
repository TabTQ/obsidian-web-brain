package dev.brain.core.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.brain.core.model.CaptureTarget
import dev.brain.core.model.PendingCapture
import dev.brain.core.network.BrainApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** What happened to a capture right after the user tapped Save. */
sealed interface CaptureOutcome {
    data class Sent(val path: String) : CaptureOutcome
    /** Saved on the phone; it goes to the brain as soon as the server can be reached. */
    data object Queued : CaptureOutcome
}

/**
 * Quick capture with an offline outbox. Every capture is written to disk first and
 * sent with an idempotency key, so a retry never adds the same text twice.
 */
@Singleton
class CaptureRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionRepository,
) {
    private val file = File(context.filesDir, "outbox.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val ser = ListSerializer(PendingCapture.serializer())
    private val lock = Mutex()
    private val pendingState = MutableStateFlow(readSync())

    /** Captures still waiting to be sent. */
    val pending: StateFlow<List<PendingCapture>> = pendingState.asStateFlow()

    suspend fun capture(text: String, target: CaptureTarget, path: String? = null, title: String? = null): CaptureOutcome {
        val item = PendingCapture(UUID.randomUUID().toString(), text, target.wire, path, title, System.currentTimeMillis())
        lock.withLock { write(read() + item) }
        return try {
            val sent = send(item)
            lock.withLock { write(read().filterNot { it.id == item.id }) }
            CaptureOutcome.Sent(sent)
        } catch (e: IOException) {
            if (e is BrainApiException && !e.isRetryable()) {
                lock.withLock { write(read().filterNot { it.id == item.id }) }
                throw e
            }
            scheduleFlush()
            CaptureOutcome.Queued
        }
    }

    /** Send everything waiting. Returns true when the outbox is empty. */
    suspend fun flush(): Boolean {
        if (session.connection.value == null) return true
        for (item in lock.withLock { read() }) {
            try {
                send(item)
                lock.withLock { write(read().filterNot { it.id == item.id }) }
            } catch (e: IOException) {
                if (e is BrainApiException && !e.isRetryable()) {
                    // The server will never take this one as it is (for example, a removed note).
                    // Keep the text by moving it to the daily note instead of losing it.
                    if (item.to != CaptureTarget.DAILY.wire) {
                        lock.withLock { write(read().map { if (it.id == item.id) it.copy(to = CaptureTarget.DAILY.wire, path = null, attempts = it.attempts + 1) else it }) }
                        continue
                    }
                    lock.withLock { write(read().map { if (it.id == item.id) it.copy(attempts = it.attempts + 1) else it }) }
                }
                return false
            }
        }
        return true
    }

    fun scheduleFlush() {
        val req = OneTimeWorkRequestBuilder<OutboxWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(OutboxWorker.NAME, ExistingWorkPolicy.KEEP, req)
    }

    suspend fun discard(id: String) = lock.withLock { write(read().filterNot { it.id == id }) }

    /** Drop everything waiting, for example when this phone is disconnected. */
    suspend fun discardAll() = lock.withLock { write(emptyList()) }

    private suspend fun send(item: PendingCapture): String =
        session.client().capture(item.text, item.to, item.id, item.path, item.title).path

    private fun BrainApiException.isRetryable() = status == 401 || status == 408 || status == 429 || status >= 500

    private fun readSync(): List<PendingCapture> = runCatching { json.decodeFromString(ser, file.readText()) }.getOrDefault(emptyList())

    private suspend fun read(): List<PendingCapture> = withContext(Dispatchers.IO) { readSync() }

    private suspend fun write(items: List<PendingCapture>) = withContext(Dispatchers.IO) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(ser, items))
        tmp.renameTo(file)
        pendingState.value = items
    }
}
