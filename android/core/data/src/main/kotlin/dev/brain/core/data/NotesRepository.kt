package dev.brain.core.data

import dev.brain.core.model.Backlink
import dev.brain.core.model.Note
import dev.brain.core.model.Pins
import dev.brain.core.model.Saved
import dev.brain.core.model.SearchResult
import dev.brain.core.model.Tree
import dev.brain.core.network.BrainApiException
import kotlinx.serialization.builtins.ListSerializer
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** A value, and whether it came from the offline cache because the server couldn't be reached. */
data class Loaded<T>(val value: T, val offline: Boolean = false)

@Singleton
class NotesRepository @Inject constructor(
    private val session: SessionRepository,
    private val cache: DiskCache,
) {
    private fun scopeKey(k: String) = (session.connection.value?.serverUrl ?: "none") + "|" + k

    /** Try the server; if it can't be reached, fall back to the last copy we saw. */
    private suspend fun <T> cached(key: String, ser: kotlinx.serialization.KSerializer<T>, fetch: suspend () -> T): Loaded<T> =
        try {
            val v = fetch()
            cache.put(scopeKey(key), ser, v)
            Loaded(v)
        } catch (e: IOException) {
            if (e is BrainApiException) throw e
            val v = cache.get(scopeKey(key), ser) ?: throw e
            Loaded(v, offline = true)
        }

    suspend fun tree(): Loaded<Tree> = cached("tree", Tree.serializer()) { session.client().tree() }
    suspend fun note(path: String): Loaded<Note> = cached("note:$path", Note.serializer()) { session.client().note(path) }
    suspend fun pins(): Loaded<Pins> = cached("pins", Pins.serializer()) { session.client().pins() }
    suspend fun backlinks(path: String): Loaded<List<Backlink>> =
        cached("backlinks:$path", ListSerializer(Backlink.serializer())) { session.client().backlinks(path) }

    suspend fun search(query: String): List<SearchResult> = session.client().search(query).results

    suspend fun save(path: String, content: String, etag: String?): Saved {
        val saved = session.client().save(path, content, etag)
        cache.put(scopeKey("note:$path"), Note.serializer(), Note(path, content, saved.etag, System.currentTimeMillis()))
        return saved
    }

    suspend fun create(path: String, content: String = ""): Saved = session.client().create(path, content)

    suspend fun dailyPath(): String = session.client().daily().path

    suspend fun setPinned(path: String, pinned: Boolean): List<String> {
        val current = session.client().pins().paths
        val next = if (pinned) (current + path).distinct() else current - path
        val saved = session.client().setPins(next)
        cache.put(scopeKey("pins"), Pins.serializer(), saved)
        return saved.paths
    }

    suspend fun clearCache() = cache.clear()
}
