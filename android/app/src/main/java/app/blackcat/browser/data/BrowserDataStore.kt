package app.blackcat.browser.data

import android.content.Context
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

data class BookmarkEntry(
    val id: String,
    val url: String,
    val title: String,
    val folderId: String?,
    val createdAt: Long
)

data class BookmarkFolder(
    val id: String,
    val name: String,
    val parentId: String?,
    val createdAt: Long
)

data class ImportedBookmark(val url: String, val title: String, val folderPath: List<String> = emptyList())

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
    @Synchronized
    fun addBookmark(url: String, title: String? = null, folderId: String? = null): Boolean {
        if (!isSafeWebUrl(url)) return false
        val existing = bookmarkEntries()
        if (existing.any { it.url == url }) return false
        val folders = bookmarkFolders()
        if (folderId != null && folders.none { it.id == folderId }) return false
        val label = title?.trim()?.take(200)?.takeIf { it.isNotBlank() } ?: bookmarkTitleFromUrl(url)
        persistBookmarkEntries(
            listOf(BookmarkEntry(newBookmarkId(), url, label, folderId, System.currentTimeMillis())) +
                existing
        )
        return true
    }

    fun isValidBookmarkUrl(url: String): Boolean = isSafeWebUrl(url)

    /** Returns structured bookmark records, migrating the original URL-only list on first access. */
    fun bookmarkEntries(): List<BookmarkEntry> {
        val encoded = prefs.getString(KEY_BOOKMARK_ENTRIES, null)
        if (encoded.isNullOrBlank()) {
            val migrated = readList(KEY_BOOKMARKS).map { url ->
                BookmarkEntry(newBookmarkId(), url, bookmarkTitleFromUrl(url), null, System.currentTimeMillis())
            }
            persistBookmarkEntries(migrated)
            return migrated
        }
        val json = runCatching { JSONArray(encoded) }.getOrNull() ?: return emptyList()
        val result = mutableListOf<BookmarkEntry>()
        val validFolderIds = bookmarkFolders().mapTo(mutableSetOf()) { it.id }
        for (index in 0 until json.length()) {
            val item = json.optJSONObject(index) ?: continue
            val url = item.optString("url")
            if (!isSafeWebUrl(url) || result.any { it.url == url }) continue
            val folderId = item.optString("folderId")
                .takeIf { it.isNotBlank() && it != "null" && it in validFolderIds }
            result.add(
                BookmarkEntry(
                    id = item.optString("id").take(100).ifBlank { newBookmarkId() },
                    url = url,
                    title = item.optString("title").take(200).ifBlank { bookmarkTitleFromUrl(url) },
                    folderId = folderId,
                    createdAt = item.optLong("createdAt", System.currentTimeMillis()).coerceAtLeast(0L)
                )
            )
        }
        return result
    }

    fun bookmarks(): List<String> = bookmarkEntries().map { it.url }

    fun bookmarkFolders(): List<BookmarkFolder> {
        val encoded = prefs.getString(KEY_BOOKMARK_FOLDERS, "[]") ?: "[]"
        val json = runCatching { JSONArray(encoded) }.getOrNull() ?: return emptyList()
        val all = mutableListOf<BookmarkFolder>()
        for (index in 0 until json.length()) {
            val item = json.optJSONObject(index) ?: continue
            val id = item.optString("id").take(100)
            val name = item.optString("name").trim().take(100)
            if (id.isBlank() || name.isBlank() || all.any { it.id == id }) continue
            all.add(
                BookmarkFolder(
                    id = id,
                    name = name,
                    parentId = item.optString("parentId").takeIf { it.isNotBlank() && it != "null" },
                    createdAt = item.optLong("createdAt", 0L).coerceAtLeast(0L)
                )
            )
        }
        val byId = all.associateBy { it.id }
        val normalized = all.map { folder ->
            if (folder.parentId == null || folder.parentId in byId) folder
            else folder.copy(parentId = null)
        }
        // Break corrupted cycles without discarding folders or their contents.
        val normalizedById = normalized.associateBy { it.id }
        val cycleMembers = mutableSetOf<String>()
        normalized.forEach { start ->
            val visitedAt = mutableMapOf<String, Int>()
            val chain = mutableListOf<String>()
            var current: BookmarkFolder? = start
            while (current != null && current.id !in visitedAt) {
                visitedAt[current.id] = chain.size
                chain.add(current.id)
                current = current.parentId?.let { normalizedById[it] }
            }
            if (current != null) {
                val cycleStart = visitedAt[current.id] ?: chain.size
                cycleMembers.addAll(chain.drop(cycleStart))
            }
        }
        return normalized.map { folder ->
            if (folder.id in cycleMembers) folder.copy(parentId = null) else folder
        }
    }

    @Synchronized
    fun addBookmarkFolder(name: String, parentId: String? = null): BookmarkFolder? {
        val safeName = name.trim().take(100)
        if (safeName.isBlank()) return null
        val folders = bookmarkFolders()
        if (parentId != null && folders.none { it.id == parentId }) return null
        val safeParent = parentId
        if (folders.any { it.parentId == safeParent && it.name.equals(safeName, ignoreCase = true) }) return null
        val folder = BookmarkFolder(newBookmarkId(), safeName, safeParent, System.currentTimeMillis())
        persistBookmarkFolders(folders + folder)
        return folder
    }

    @Synchronized
    fun renameBookmarkFolder(folderId: String, name: String): Boolean {
        val safeName = name.trim().take(100)
        if (safeName.isBlank()) return false
        val folders = bookmarkFolders()
        val target = folders.firstOrNull { it.id == folderId } ?: return false
        if (folders.any { it.id != folderId && it.parentId == target.parentId && it.name.equals(safeName, true) }) return false
        persistBookmarkFolders(folders.map { if (it.id == folderId) it.copy(name = safeName) else it })
        return true
    }

    @Synchronized
    fun moveBookmark(bookmarkId: String, folderId: String?): Boolean {
        val entries = bookmarkEntries()
        if (entries.none { it.id == bookmarkId }) return false
        if (folderId != null && bookmarkFolders().none { it.id == folderId }) return false
        persistBookmarkEntries(entries.map { if (it.id == bookmarkId) it.copy(folderId = folderId) else it })
        return true
    }

    @Synchronized
    fun moveBookmarkFolder(folderId: String, parentId: String?): Boolean {
        val folders = bookmarkFolders()
        val target = folders.firstOrNull { it.id == folderId } ?: return false
        if (parentId == folderId || (parentId != null && folders.none { it.id == parentId })) return false
        val descendants = mutableSetOf(folderId)
        var changed = true
        while (changed) {
            changed = false
            folders.filter { it.parentId != null && it.parentId in descendants }.forEach { if (descendants.add(it.id)) changed = true }
        }
        if (parentId != null && parentId in descendants) return false
        if (folders.any { it.id != folderId && it.parentId == parentId && it.name.equals(target.name, true) }) return false
        persistBookmarkFolders(folders.map { if (it.id == folderId) it.copy(parentId = parentId) else it })
        return true
    }

    /** Deleting a folder keeps its contents by moving them to the folder's parent atomically. */
    @Synchronized
    fun removeBookmarkFolder(folderId: String): Boolean {
        val folders = bookmarkFolders()
        val target = folders.firstOrNull { it.id == folderId } ?: return false
        val updatedFolders = folders.filterNot { it.id == folderId }.map {
            if (it.parentId == folderId) it.copy(parentId = target.parentId) else it
        }
        val updatedEntries = bookmarkEntries().map {
            if (it.folderId == folderId) it.copy(folderId = target.parentId) else it
        }
        val safeEntries = updatedEntries.filter { isSafeWebUrl(it.url) }.distinctBy { it.url }
        return prefs.edit()
            .putString(KEY_BOOKMARK_FOLDERS, bookmarkFoldersJson(updatedFolders).toString())
            .putString(KEY_BOOKMARK_ENTRIES, bookmarkEntriesJson(safeEntries).toString())
            .putString(KEY_BOOKMARKS, safeEntries.map { it.url }.joinToString("\n"))
            .commit()
    }

    @Synchronized
    fun renameBookmark(bookmarkId: String, title: String): Boolean {
        val safeTitle = title.trim().take(200)
        if (safeTitle.isBlank()) return false
        val entries = bookmarkEntries()
        if (entries.none { it.id == bookmarkId }) return false
        persistBookmarkEntries(entries.map { if (it.id == bookmarkId) it.copy(title = safeTitle) else it })
        return true
    }

    @Synchronized
    fun removeBookmarkById(bookmarkId: String) {
        persistBookmarkEntries(bookmarkEntries().filterNot { it.id == bookmarkId })
    }

    @Synchronized
    fun removeBookmark(url: String) {
        persistBookmarkEntries(bookmarkEntries().filterNot { it.url == url })
    }

    @Synchronized
    fun importBookmarks(items: List<ImportedBookmark>): Int {
        // Build the complete import in memory, then commit all related metadata together.
        // Existing records are never evicted to make room for imported entries.
        val entries = bookmarkEntries().toMutableList()
        val folders = bookmarkFolders().toMutableList()
        val knownUrls = entries.mapTo(mutableSetOf()) { it.url }
        var imported = 0

        items.forEach { item ->
            val url = item.url.trim()
            if (!isSafeWebUrl(url) || !knownUrls.add(url)) return@forEach

            var parentId: String? = null
            item.folderPath.asSequence()
                .map { it.trim().take(100) }
                .filter { it.isNotBlank() }
                .take(128)
                .forEach { name ->
                    val existing = folders.firstOrNull {
                        it.parentId == parentId && it.name.equals(name, ignoreCase = true)
                    }
                    val folder = existing ?: BookmarkFolder(
                        newBookmarkId(), name, parentId, System.currentTimeMillis()
                    ).also { folders.add(it) }
                    parentId = folder.id
                }

            entries.add(
                BookmarkEntry(
                    newBookmarkId(), url,
                    item.title.trim().take(200).ifBlank { bookmarkTitleFromUrl(url) },
                    parentId, System.currentTimeMillis()
                )
            )
            imported++
        }

        if (imported == 0) return 0
        val entriesJson = bookmarkEntriesJson(entries)
        val foldersJson = bookmarkFoldersJson(folders)
        val urls = entries.filter { isSafeWebUrl(it.url) }.distinctBy { it.url }.map { it.url }
        val saved = prefs.edit()
            .putString(KEY_BOOKMARK_ENTRIES, entriesJson.toString())
            .putString(KEY_BOOKMARKS, urls.joinToString("\n"))
            .putString(KEY_BOOKMARK_FOLDERS, foldersJson.toString())
            .commit()
        check(saved) { "The imported bookmarks could not be saved. Existing bookmarks were kept." }
        return imported
    }

    private fun bookmarkEntriesJson(entries: List<BookmarkEntry>): JSONArray = JSONArray().apply {
        entries.filter { isSafeWebUrl(it.url) }.distinctBy { it.url }.forEach { item ->
            put(
                JSONObject()
                    .put("id", item.id)
                    .put("url", item.url)
                    .put("title", item.title.take(200))
                    .put("folderId", item.folderId)
                    .put("createdAt", item.createdAt)
            )
        }
    }

    private fun bookmarkFoldersJson(folders: List<BookmarkFolder>): JSONArray = JSONArray().apply {
        folders.distinctBy { it.id }.forEach { folder ->
            put(
                JSONObject()
                    .put("id", folder.id)
                    .put("name", folder.name.take(100))
                    .put("parentId", folder.parentId)
                    .put("createdAt", folder.createdAt)
            )
        }
    }

    private fun persistBookmarkEntries(entries: List<BookmarkEntry>) {
        val safeEntries = entries.filter { isSafeWebUrl(it.url) }.distinctBy { it.url }
        prefs.edit()
            .putString(KEY_BOOKMARK_ENTRIES, bookmarkEntriesJson(safeEntries).toString())
            .putString(KEY_BOOKMARKS, safeEntries.map { it.url }.joinToString("\n"))
            .apply()
    }

    private fun persistBookmarkFolders(folders: List<BookmarkFolder>) {
        prefs.edit().putString(KEY_BOOKMARK_FOLDERS, bookmarkFoldersJson(folders).toString()).apply()
    }

    private fun bookmarkTitleFromUrl(url: String): String = runCatching {
        URI(url).host?.removePrefix("www.")?.ifBlank { url } ?: url
    }.getOrDefault(url).take(200)

    private fun newBookmarkId(): String = java.util.UUID.randomUUID().toString()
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
            .put("bookmarks", JSONArray(bookmarks().filter(::isSafeWebUrl)))
            .put("bookmarkEntries", JSONArray().apply {
                bookmarkEntries().forEach { item ->
                    put(JSONObject().put("id", item.id).put("url", item.url).put("title", item.title)
                        .put("folderId", item.folderId).put("createdAt", item.createdAt))
                }
            })
            .put("bookmarkFolders", JSONArray().apply {
                bookmarkFolders().forEach { folder ->
                    put(JSONObject().put("id", folder.id).put("name", folder.name)
                        .put("parentId", folder.parentId).put("createdAt", folder.createdAt))
                }
            })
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

        fun readSafeUrls(key: String, maxItems: Int? = null): List<String> {
            val array = root.optJSONArray(key) ?: JSONArray()
            if (maxItems != null) {
                require(array.length() <= maxItems) { "Backup contains too many $key entries." }
            }
            val values = mutableListOf<String>()
            for (index in 0 until array.length()) {
                val value = array.optString(index)
                if (isSafeWebUrl(value) && value !in values) values.add(value)
            }
            return values
        }

        val importedHistory = readSafeUrls("history", MAX_HISTORY)
        val importedBookmarks = readSafeUrls("bookmarks")
        val foldersArray = root.optJSONArray("bookmarkFolders") ?: JSONArray()
        val importedFolders = mutableListOf<BookmarkFolder>()
        for (index in 0 until foldersArray.length()) {
            val item = foldersArray.optJSONObject(index) ?: continue
            val id = item.optString("id").take(100)
            val name = item.optString("name").trim().take(100)
            if (id.isNotBlank() && name.isNotBlank() && importedFolders.none { it.id == id }) {
                importedFolders.add(BookmarkFolder(
                    id, name,
                    item.optString("parentId").takeIf { it.isNotBlank() && it != "null" },
                    item.optLong("createdAt", 0L).coerceAtLeast(0L)
                ))
            }
        }
        val validFolderIds = importedFolders.map { it.id }.toSet()
        val entriesArray = root.optJSONArray("bookmarkEntries")
        val importedEntries = mutableListOf<BookmarkEntry>()
        if (entriesArray != null) {
            for (index in 0 until entriesArray.length()) {
                val item = entriesArray.optJSONObject(index) ?: continue
                val url = item.optString("url")
                if (!isSafeWebUrl(url) || importedEntries.any { it.url == url }) continue
                importedEntries.add(BookmarkEntry(
                    item.optString("id").take(100).ifBlank { newBookmarkId() },
                    url,
                    item.optString("title").take(200).ifBlank { bookmarkTitleFromUrl(url) },
                    item.optString("folderId").takeIf { it in validFolderIds },
                    item.optLong("createdAt", System.currentTimeMillis()).coerceAtLeast(0L)
                ))
            }
        } else {
            importedBookmarks.forEach { url ->
                importedEntries.add(BookmarkEntry(newBookmarkId(), url, bookmarkTitleFromUrl(url), null, System.currentTimeMillis()))
            }
        }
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
        val bookmarkEntriesJson = JSONArray().apply {
            importedEntries.forEach { item ->
                put(JSONObject().put("id", item.id).put("url", item.url).put("title", item.title)
                    .put("folderId", item.folderId).put("createdAt", item.createdAt))
            }
        }
        val bookmarkFoldersJson = JSONArray().apply {
            importedFolders.forEach { folder ->
                put(JSONObject().put("id", folder.id).put("name", folder.name)
                    .put("parentId", folder.parentId).put("createdAt", folder.createdAt))
            }
        }
        val saved = prefs.edit()
            .putString(KEY_HISTORY, importedHistory.joinToString("\n"))
            .putString(KEY_BOOKMARKS, importedEntries.map { it.url }.joinToString("\n"))
            .putString(KEY_BOOKMARK_ENTRIES, bookmarkEntriesJson.toString())
            .putString(KEY_BOOKMARK_FOLDERS, bookmarkFoldersJson.toString())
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
        prefs.edit().remove(KEY_HISTORY).remove(KEY_BOOKMARKS)
            .remove(KEY_BOOKMARK_ENTRIES).remove(KEY_BOOKMARK_FOLDERS).apply()
    }

    /** Clear browser-owned browsing metadata, not the actual files saved by the user. */
    fun clearAllBrowserMetadata() {
        prefs.edit()
            .remove(KEY_HISTORY)
            .remove(KEY_BOOKMARKS)
            .remove(KEY_BOOKMARK_ENTRIES)
            .remove(KEY_BOOKMARK_FOLDERS)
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
        private const val KEY_BOOKMARK_ENTRIES = "bookmark_entries_v2"
        private const val KEY_BOOKMARK_FOLDERS = "bookmark_folders_v1"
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
