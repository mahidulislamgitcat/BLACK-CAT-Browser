package app.blackcat.browser.data

import android.content.Context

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
    fun clearBrowserMetadata() {
        prefs.edit().remove(KEY_HISTORY).remove(KEY_BOOKMARKS).apply()
    }
    private fun readList(key: String): List<String> =
        prefs.getString(key, "").orEmpty().split("\n").filter { it.isNotBlank() }

    companion object {
        private const val KEY_HISTORY = "history"
        private const val KEY_BOOKMARKS = "bookmarks"
        private const val MAX_HISTORY = 500
    }
}
