package dev.brain.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What a device key is allowed to do. Mirrors the server's scopes. */
@Serializable
enum class Scope {
    @SerialName("read") READ,
    @SerialName("write") WRITE,
    @SerialName("full") FULL;

    val canWrite: Boolean get() = this != READ
}

@Serializable
data class Health(
    val ok: Boolean,
    val service: String = "",
    val version: String = "",
    val setupComplete: Boolean = false,
)

@Serializable
data class Device(
    val id: String,
    val name: String,
    val scope: Scope,
    val hint: String = "",
    val createdAt: Long = 0,
    val lastUsedAt: Long? = null,
)

@Serializable
data class PairResult(val key: String, val device: Device)

@Serializable
data class Me(val ok: Boolean = true, val kind: String = "", val scope: Scope = Scope.READ, val device: MeDevice? = null)

@Serializable
data class MeDevice(val id: String, val name: String)

@Serializable
data class TreeFile(val path: String, val size: Long = 0, val mtime: Long = 0, val ctime: Long = 0) {
    val isNote: Boolean get() = path.endsWith(".md", ignoreCase = true)
    val title: String get() = path.substringAfterLast('/').removeSuffix(".md")
    val folder: String get() = path.substringBeforeLast('/', "")
}

@Serializable
data class Tree(val files: List<TreeFile> = emptyList(), val folders: List<String> = emptyList())

@Serializable
data class Note(
    val path: String,
    val content: String,
    val etag: String,
    val mtime: Long = 0,
    val ctime: Long = 0,
) {
    val title: String get() = path.substringAfterLast('/').removeSuffix(".md")
}

@Serializable
data class Saved(val path: String, val etag: String)

@Serializable
data class SearchMatch(val line: Int, val text: String, val ranges: List<List<Int>> = emptyList())

@Serializable
data class SearchResult(
    val path: String,
    val matches: List<SearchMatch> = emptyList(),
    val nameMatch: Boolean = false,
    val score: Double = 0.0,
) {
    val title: String get() = path.substringAfterLast('/').removeSuffix(".md")
}

@Serializable
data class SearchResponse(val query: String = "", val results: List<SearchResult> = emptyList())

@Serializable
data class Pins(val paths: List<String> = emptyList())

@Serializable
data class DailyNote(val path: String, val created: Boolean = false)

@Serializable
data class CaptureResult(val path: String, val replayed: Boolean = false)

@Serializable
data class Backlink(val source: String, val line: Int = 0, val context: String = "")

/** Where a quick capture goes. */
enum class CaptureTarget(val wire: String) { DAILY("daily"), NEW("new"), NOTE("note") }

/** A capture waiting to be sent; kept on disk until the server confirms it. */
@Serializable
data class PendingCapture(
    val id: String,
    val text: String,
    val to: String = CaptureTarget.DAILY.wire,
    val path: String? = null,
    val title: String? = null,
    val createdAt: Long,
    val attempts: Int = 0,
)

/** One change on the server, from the live event stream. */
@Serializable
data class VaultEvent(
    val type: String,
    val path: String? = null,
    val from: String? = null,
    val to: String? = null,
    val etag: String? = null,
)
