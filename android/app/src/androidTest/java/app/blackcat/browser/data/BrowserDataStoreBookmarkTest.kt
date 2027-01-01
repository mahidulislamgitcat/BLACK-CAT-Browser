package app.blackcat.browser.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserDataStoreBookmarkTest {
    private lateinit var context: Context
    private lateinit var store: BrowserDataStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().clear().commit()
        store = BrowserDataStore(context)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun addingMoreThanFiveHundredBookmarksDoesNotEvictOlderEntries() {
        repeat(501) { index ->
            assertTrue(
                "Bookmark $index should be saved",
                store.addBookmark("https://example.com/page/$index", "Page $index")
            )
        }

        val entries = store.bookmarkEntries()
        assertEquals(501, entries.size)
        assertTrue(entries.any { it.url == "https://example.com/page/0" })
        assertTrue(entries.any { it.url == "https://example.com/page/500" })
    }

    @Test
    fun importingAtLargeCollectionKeepsOldEntriesAndReturnsActualImportCount() {
        repeat(501) { index ->
            assertTrue(store.addBookmark("https://example.com/saved/$index", "Saved $index"))
        }

        val imported = store.importBookmarks(
            listOf(
                ImportedBookmark("https://example.com/saved/0", "Already saved"),
                ImportedBookmark("https://new.example.org/one", "New one"),
                ImportedBookmark("https://new.example.org/one", "Duplicate in import"),
                ImportedBookmark("javascript:alert(1)", "Unsafe")
            )
        )

        val entries = store.bookmarkEntries()
        assertEquals(1, imported)
        assertEquals(502, entries.size)
        assertTrue(entries.any { it.url == "https://example.com/saved/0" })
        assertTrue(entries.any { it.url == "https://new.example.org/one" })
        assertTrue(entries.none { it.url.startsWith("javascript:", true) })
    }

    @Test
    fun bookmarkOperationsRejectUnknownNullableFolderIds() {
        assertFalse(
            store.addBookmark(
                "https://example.com/orphan",
                "Orphan",
                folderId = "missing-folder"
            )
        )

        assertTrue(store.addBookmark("https://example.com/root", "Root"))
        val id = store.bookmarkEntries().single().id
        assertFalse(store.moveBookmark(id, "missing-folder"))
        assertTrue(store.moveBookmark(id, null))
    }

    private companion object {
        const val PREFERENCES = "blackcat_browser_core"
    }
}
