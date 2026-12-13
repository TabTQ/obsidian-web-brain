package dev.brain.core.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Small JSON cache so recent notes, the file list and pins can be read offline. */
@Singleton
class DiskCache @Inject constructor(@ApplicationContext context: Context) {
    private val dir = File(context.filesDir, "brain-cache").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    private fun file(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, hash.take(32) + ".json")
    }

    suspend fun <T> put(key: String, ser: KSerializer<T>, value: T) = withContext(Dispatchers.IO) {
        runCatching {
            val f = file(key)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(json.encodeToString(ser, value))
            tmp.renameTo(f)
        }
        trim()
    }

    suspend fun <T> get(key: String, ser: KSerializer<T>): T? = withContext(Dispatchers.IO) {
        runCatching { file(key).takeIf { it.exists() }?.readText()?.let { json.decodeFromString(ser, it) } }.getOrNull()
    }

    suspend fun clear() = withContext(Dispatchers.IO) { dir.listFiles()?.forEach { it.delete() } }

    /** Keep the cache small: drop the oldest files past 300. */
    private fun trim() {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_FILES).forEach { it.delete() }
    }

    private companion object { const val MAX_FILES = 300 }
}
