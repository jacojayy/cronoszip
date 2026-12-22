package herz.cronos.utility.browser

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BrowserHistoryEntry(
    val url: String,
    val title: String,
    val visitedAt: Long,
)

@Serializable
data class BrowserBookmark(
    val url: String,
    val title: String,
    val savedAt: Long,
    val favicon: String? = null,
)

@Serializable
data class BrowserSettings(
    val searchEngine: BrowserSearchEngine = BrowserSearchEngine.DuckDuckGo,
    /** Blank keeps the built-in Cronos start page; otherwise a custom home URL. */
    val homeUrl: String = "",
    val desktopMode: Boolean = false,
    val textZoom: Int = 100,
    val autoGrabFiles: Boolean = true,
)

/** Persistent browser history, bookmarks and browser preferences. */
class BrowserStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("cronoszip.browser", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadSettings(): BrowserSettings = runCatching {
        prefs.getString(KEY_SETTINGS, null)?.let { json.decodeFromString<BrowserSettings>(it) }
    }.getOrNull() ?: BrowserSettings()

    fun saveSettings(settings: BrowserSettings) {
        runCatching { prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply() }
    }

    fun clearBookmarks() {
        prefs.edit().remove(KEY_BOOKMARKS).apply()
    }

    fun loadHistory(): List<BrowserHistoryEntry> = decodeList(prefs.getString(KEY_HISTORY, null))

    fun addHistory(url: String, title: String, now: Long = System.currentTimeMillis()): List<BrowserHistoryEntry> {
        if (url.isBlank()) return loadHistory()
        val cleanedTitle = title.trim().ifBlank { BrowserLogic.hostOf(url).ifBlank { url } }
        val updated = (listOf(BrowserHistoryEntry(url, cleanedTitle, now)) + loadHistory().filterNot { it.url == url })
            .take(MAX_HISTORY)
        saveHistory(updated)
        return updated
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun loadBookmarks(): List<BrowserBookmark> = decodeList(prefs.getString(KEY_BOOKMARKS, null))

    /** Returns the new bookmark list and whether [url] is now bookmarked. */
    fun toggleBookmark(
        url: String,
        title: String,
        now: Long = System.currentTimeMillis(),
    ): Pair<List<BrowserBookmark>, Boolean> {
        if (url.isBlank()) return loadBookmarks() to false
        val current = loadBookmarks()
        val exists = current.any { it.url == url }
        val updated = if (exists) {
            current.filterNot { it.url == url }
        } else {
            val cleanedTitle = title.trim().ifBlank { BrowserLogic.hostOf(url).ifBlank { url } }
            listOf(BrowserBookmark(url, cleanedTitle, now)) + current
        }
        saveBookmarks(updated)
        return updated to !exists
    }

    fun removeBookmark(url: String): List<BrowserBookmark> {
        val updated = loadBookmarks().filterNot { it.url == url }
        saveBookmarks(updated)
        return updated
    }

    private fun saveHistory(entries: List<BrowserHistoryEntry>) {
        runCatching { prefs.edit().putString(KEY_HISTORY, json.encodeToString(entries)).apply() }
    }

    private fun saveBookmarks(entries: List<BrowserBookmark>) {
        runCatching { prefs.edit().putString(KEY_BOOKMARKS, json.encodeToString(entries)).apply() }
    }

    private inline fun <reified T> decodeList(raw: String?): List<T> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<T>>(raw) }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_HISTORY = "history"
        const val KEY_BOOKMARKS = "bookmarks"
        const val KEY_SETTINGS = "settings"
        const val MAX_HISTORY = 150
    }
}
