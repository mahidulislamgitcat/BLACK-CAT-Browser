package app.blackcat.browser.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Browser-owned metadata only; website storage remains owned by GeckoView. */
class BrowserDataStore(context: Context) {
    private val prefs = context.getSharedPreferences("blackcat_browser_core", Context.MODE_PRIVATE)

    fun addHistory(url: String) {
        val items = history().filterNot { it == url }.toMutableList()
        items.add(0, url)
        prefs.edit().putString(KEY_HISTORY, items.take(MAX_HISTORY).joinToString("\n")).apply()
    }
    fun history(): List<String> = readList(KEY_HISTORY)
    fun addBookmark(url: String) {
        val items = bookmarks().toMutableList()
        if (url !in items) items.add(0, url)
        prefs.edit().putString(KEY_BOOKMARKS, items.joinToString("\n")).apply()
    }
    fun bookmarks(): List<String> = readList(KEY_BOOKMARKS)
    fun removeBookmark(url: String) {
        prefs.edit().putString(KEY_BOOKMARKS, bookmarks().filterNot { it == url }.joinToString("\n")).apply()
    }
    fun addDownload(record: DownloadRecord) {
        val items = downloads().filterNot { it.contentUri == record.contentUri }.toMutableList()
        items.add(0, record)
        val json = JSONArray()
        items.take(MAX_DOWNLOADS).forEach { item ->
            json.put(
                JSONObject()
                    .put("sourceUrl", item.sourceUrl)
                    .put("fileName", item.fileName)
                    .put("mimeType", item.mimeType)
                    .put("contentUri", item.contentUri)
                    .put("completedAt", item.completedAt)
                    .put("sizeBytes", item.sizeBytes)
            )
        }
        prefs.edit().putString(KEY_DOWNLOADS, json.toString()).apply()
    }

    fun downloads(): List<DownloadRecord> {
        val encoded = prefs.getString(KEY_DOWNLOADS, "[]") ?: "[]"
        val json = runCatching { JSONArray(encoded) }.getOrNull() ?: return emptyList()
        val result = mutableListOf<DownloadRecord>()
        for (index in 0 until json.length()) {
            val item = json.optJSONObject(index) ?: continue
            val contentUri = item.optString("contentUri")
            if (contentUri.isBlank()) continue
            result.add(
                DownloadRecord(
                    sourceUrl = item.optString("sourceUrl"),
                    fileName = item.optString("fileName", "download"),
                    mimeType = item.optString("mimeType", "application/octet-stream"),
                    contentUri = contentUri,
                    completedAt = item.optLong("completedAt"),
                    sizeBytes = item.optLong("sizeBytes")
                )
            )
        }
        return result
    }

    fun clearBrowserMetadata() {
        prefs.edit().remove(KEY_HISTORY).remove(KEY_BOOKMARKS).apply()
    }

    /** Clear browser-owned browsing metadata, not the actual files saved by the user. */
    fun clearAllBrowserMetadata() {
        prefs.edit()
            .remove(KEY_HISTORY)
            .remove(KEY_BOOKMARKS)
            .remove(KEY_DOWNLOADS)
            .apply()
    }
    private fun readList(key: String): List<String> =
        prefs.getString(key, "").orEmpty().split("\n").filter { it.isNotBlank() }

    companion object {
        private const val KEY_HISTORY = "history"
        private const val KEY_BOOKMARKS = "bookmarks"
        private const val KEY_DOWNLOADS = "downloads_v1"
        private const val MAX_HISTORY = 500
        private const val MAX_DOWNLOADS = 200
    }
}
