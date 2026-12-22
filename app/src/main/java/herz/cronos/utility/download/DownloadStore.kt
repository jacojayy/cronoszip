package herz.cronos.utility.download

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persists download tasks so paused or finished downloads survive an app restart. */
class DownloadStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("cronoszip.downloads", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun load(): List<DownloadTask> {
        val raw = prefs.getString(KEY_TASKS, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<DownloadTask>>(raw)
        }.getOrDefault(emptyList())
    }

    fun save(tasks: List<DownloadTask>) {
        runCatching {
            prefs.edit().putString(KEY_TASKS, json.encodeToString(tasks)).apply()
        }
    }

    private companion object {
        const val KEY_TASKS = "tasks"
    }
}
