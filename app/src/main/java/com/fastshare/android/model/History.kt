package com.fastshare.android.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One finished transfer, kept so the History tab and "Recently received" can list it. */
data class HistoryEntry(
    val time: Long,
    val received: Boolean,
    val peer: String,
    val firstName: String,
    val firstMime: String,
    val count: Int,
    val bytes: Long,
    /** Average speed in bytes per second, when it could be measured. */
    val speed: Long?,
    /** Set when a whole folder was shared: its name. */
    val folder: String?,
    /** The first file's address, for a file you sent (so tapping it can open it). Received files are found by name. */
    val firstUri: String? = null,
)

/** Numbers for the Delivered screen, measured from the transfer that just finished. */
data class DoneStats(val bytes: Long, val seconds: Double?, val count: Int, val peer: String?, val received: Boolean)

/** A small, private log of finished transfers. Names and sizes only, never file contents. */
object HistoryStore {
    private const val FILE = "history"
    private const val KEY = "entries"
    private const val LIMIT = 200

    fun load(context: Context): List<HistoryEntry> = runCatching {
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { i -> runCatching { array.getJSONObject(i).toEntry() }.getOrNull() }
    }.getOrDefault(emptyList())

    // Several sends can finish together: each load-and-save waits its turn, so none overwrites another's entry.
    @Synchronized
    fun add(context: Context, entry: HistoryEntry): List<HistoryEntry> {
        val list = (listOf(entry) + load(context)).take(LIMIT)
        val array = JSONArray()
        list.forEach { array.put(it.toJson()) }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
        return list
    }

    private fun HistoryEntry.toJson() = JSONObject()
        .put("time", time).put("received", received).put("peer", peer).put("first", firstName).put("mime", firstMime)
        .put("count", count).put("bytes", bytes).put("speed", speed ?: -1L).put("folder", folder ?: "").put("uri", firstUri ?: "")

    private fun JSONObject.toEntry() = HistoryEntry(
        time = getLong("time"), received = getBoolean("received"), peer = optString("peer"), firstName = optString("first"),
        firstMime = optString("mime"), count = optInt("count", 1), bytes = optLong("bytes"),
        speed = optLong("speed", -1L).takeIf { it > 0 }, folder = optString("folder").takeIf { it.isNotEmpty() },
        firstUri = optString("uri").takeIf { it.isNotEmpty() },
    )
}

/** What the History tab's chips show. */
enum class Filter(val label: String) { All("All"), Photos("Photos"), Received("Received"), Sent("Sent") }

/** Searching and filtering the finished transfers. Pure, so it is easy to test. */
object History {
    private val imageExtensions = setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif")

    /** Entries whose file name, folder name or device name contains [query] (ignoring case), narrowed by [kind]. */
    fun filter(entries: List<HistoryEntry>, query: String, kind: Filter): List<HistoryEntry> {
        val needle = query.trim()
        return entries.filter { entry ->
            val kindOk = when (kind) {
                Filter.All -> true
                Filter.Photos -> entry.folder == null && entry.firstName.substringAfterLast('.', "").lowercase() in imageExtensions
                Filter.Received -> entry.received
                Filter.Sent -> !entry.received
            }
            kindOk && (needle.isEmpty() || listOfNotNull(entry.firstName, entry.folder, entry.peer).any { it.contains(needle, ignoreCase = true) })
        }
    }
}
