package app.blackcat.browser.data

import android.content.Context
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

/** Browser-owned metadata only; website storage remains owned by GeckoView. */
class BrowserDataStore(context: Context) {
    private val prefs = context.getSharedPreferences("blackcat_browser_core", Context.MODE_PRIVATE)

    fun addHistory(url: String) {
        if (!isSafeWebUrl(url)) return
        val items = history().filterNot { it == url }.toMutableList()
        items.add(0, url)
        prefs.edit().putString(KEY_HISTORY, items.take(MAX_HISTORY).joinToString("\n")).apply()
    }
    fun history(): List<String> = readList(KEY_HISTORY)
    fun addBookmark(url: String) {
        if (!isSafeWebUrl(url)) return
        val items = bookmarks().toMutableList()
        if (url !in items) items.add(0, url)
        prefs.edit().putString(KEY_BOOKMARKS, items.take(MAX_HISTORY).joinToString("\n")).apply()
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

    fun createEncryptedBackupPayload(searchProviderId: String): ByteArray {
        val root = JSONObject()
            .put("format", BACKUP_FORMAT)
            .put("schemaVersion", BACKUP_SCHEMA_VERSION)
            .put("createdAt", System.currentTimeMillis())
            .put("searchProviderId", searchProviderId)
            .put("history", JSONArray(history().filter(::isSafeWebUrl).take(MAX_HISTORY)))
            .put("bookmarks", JSONArray(bookmarks().filter(::isSafeWebUrl).take(MAX_HISTORY)))
        val openTabJson = JSONArray()
        openTabs().filter { isSafeWebUrl(it.url) }.take(MAX_OPEN_TABS).forEach { tab ->
            openTabJson.put(
                JSONObject()
                    .put("url", tab.url)
                    .put("title", tab.title.take(200))
                    .put("isSelected", tab.isSelected)
            )
        }
        root.put("openTabs", openTabJson)
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    /** Validates the entire backup before replacing local browser metadata. */
    fun importEncryptedBackupPayload(payload: ByteArray): ImportedBackupSummary {
        require(payload.size <= MAX_BACKUP_BYTES) { "Backup file is too large." }
        val root = JSONObject(payload.toString(Charsets.UTF_8))
        require(root.optString("format") == BACKUP_FORMAT) { "This is not a BLACK CAT backup." }
        require(root.optInt("schemaVersion", -1) == BACKUP_SCHEMA_VERSION) {
            "This backup version is not supported."
        }

        fun readSafeUrls(key: String, maxItems: Int): List<String> {
            val array = root.optJSONArray(key) ?: JSONArray()
            require(array.length() <= maxItems) { "Backup contains too many $key entries." }
            val values = mutableListOf<String>()
            for (index in 0 until array.length()) {
                val value = array.optString(index)
                if (isSafeWebUrl(value) && value !in values) values.add(value)
            }
            return values
        }

        val importedHistory = readSafeUrls("history", MAX_HISTORY)
        val importedBookmarks = readSafeUrls("bookmarks", MAX_HISTORY)
        val tabsArray = root.optJSONArray("openTabs") ?: JSONArray()
        require(tabsArray.length() <= MAX_OPEN_TABS) { "Backup contains too many open tabs." }
        val importedTabs = mutableListOf<OpenTabRecord>()
        for (index in 0 until tabsArray.length()) {
            val item = tabsArray.optJSONObject(index) ?: continue
            val url = item.optString("url")
            if (isSafeWebUrl(url)) {
                importedTabs.add(
                    OpenTabRecord(
                        url = url,
                        title = item.optString("title", "New tab").take(200),
                        isSelected = item.optBoolean("isSelected", false)
                    )
                )
            }
        }
        if (importedTabs.isNotEmpty() && importedTabs.none { it.isSelected }) {
            importedTabs[importedTabs.lastIndex] =
                importedTabs.last().copy(isSelected = true)
        }
        val searchProvider = root.optString("searchProviderId", "google")
            .take(64).ifBlank { "google" }

        val tabsJson = JSONArray()
        importedTabs.forEach { tab ->
            tabsJson.put(
                JSONObject()
                    .put("url", tab.url)
                    .put("title", tab.title)
                    .put("isSelected", tab.isSelected)
            )
        }
        val saved = prefs.edit()
            .putString(KEY_HISTORY, importedHistory.joinToString("\n"))
            .putString(KEY_BOOKMARKS, importedBookmarks.joinToString("\n"))
            .putString(KEY_OPEN_TABS, tabsJson.toString())
            .commit()
        check(saved) { "Could not persist the imported browser backup." }

        return ImportedBackupSummary(
            historyCount = importedHistory.size,
            bookmarkCount = importedBookmarks.size,
            tabCount = importedTabs.size,
            searchProviderId = searchProvider
        )
    }

    private fun isSafeWebUrl(value: String): Boolean {
        if (value.isBlank() || value.length > MAX_URL_LENGTH) return false
        return runCatching {
            val uri = URI(value)
            (uri.scheme.equals("https", ignoreCase = true) ||
                uri.scheme.equals("http", ignoreCase = true)) &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port in 1..65535) &&
                value.none { it.isISOControl() }
        }.getOrDefault(false)
    }

    fun saveOpenTabs(tabs: List<OpenTabRecord>) {
        val safeTabs = tabs.filter { isSafeWebUrl(it.url) }.take(MAX_OPEN_TABS)
        val selectedIndex = safeTabs.indexOfLast { it.isSelected }
            .takeIf { it >= 0 } ?: safeTabs.lastIndex
        val json = JSONArray()
        safeTabs.forEachIndexed { index, tab ->
            json.put(
                JSONObject()
                    .put("url", tab.url)
                    .put("title", tab.title.take(200))
                    .put("isSelected", index == selectedIndex)
            )
        }
        prefs.edit().putString(KEY_OPEN_TABS, json.toString()).apply()
    }

    fun openTabs(): List<OpenTabRecord> {
        val encoded = prefs.getString(KEY_OPEN_TABS, "[]") ?: "[]"
        val json = runCatching { JSONArray(encoded) }.getOrNull() ?: return emptyList()
        val result = mutableListOf<OpenTabRecord>()
        for (index in 0 until json.length()) {
            val item = json.optJSONObject(index) ?: continue
            val url = item.optString("url")
            if (!isSafeWebUrl(url) || result.size >= MAX_OPEN_TABS) continue
            result.add(
                OpenTabRecord(
                    url = url,
                    title = item.optString("title", "New tab"),
                    isSelected = item.optBoolean("isSelected", false)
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
            .remove(KEY_OPEN_TABS)
            .apply()
    }
    private fun readList(key: String): List<String> =
        prefs.getString(key, "").orEmpty().split("\n")
            .filter(::isSafeWebUrl)
            .distinct()
            .take(MAX_HISTORY)

    companion object {
        private const val KEY_HISTORY = "history"
        private const val KEY_BOOKMARKS = "bookmarks"
        private const val KEY_DOWNLOADS = "downloads_v1"
        private const val KEY_OPEN_TABS = "open_tabs_v1"
        private const val MAX_HISTORY = 500
        private const val MAX_OPEN_TABS = 20
        private const val MAX_BACKUP_BYTES = 5 * 1024 * 1024
        private const val MAX_URL_LENGTH = 4096
        private const val BACKUP_FORMAT = "black-cat-browser-backup"
        private const val BACKUP_SCHEMA_VERSION = 1
        private const val MAX_DOWNLOADS = 200
    }
}
