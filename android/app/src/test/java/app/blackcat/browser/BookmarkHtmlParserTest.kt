package app.blackcat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkHtmlParserTest {
    @Test
    fun decodesNamedAndNumericEntitiesInTitlesAndUrls() {
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
              <DT><A HREF="https://example.com/?a=1&amp;b=2">A &copy; &#x1F600;</A>
            </DL>
        """.trimIndent()

        val bookmarks = BookmarkHtmlParser.parse(html)

        assertEquals(1, bookmarks.size)
        assertEquals("https://example.com/?a=1&b=2", bookmarks.single().url)
        assertEquals("A © 😀", bookmarks.single().title)
    }

    @Test
    fun preservesNestedFolderHierarchyAndSkipsUnsafeLinks() {
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
              <DT><H3>Reading &amp; &#x1F4DA;</H3>
              <DL><p>
                <DT><H3>Nested</H3>
                <DL><p>
                  <DT><A HREF="https://example.com/page">Example</A>
                  <DT><A HREF="javascript:alert(1)">Unsafe</A>
                </DL><p>
              </DL><p>
            </DL>
        """.trimIndent()

        val bookmarks = BookmarkHtmlParser.parse(html)

        assertEquals(1, bookmarks.size)
        assertEquals(listOf("Reading & 📚", "Nested"), bookmarks.single().folderPath)
        assertEquals("https://example.com/page", bookmarks.single().url)
        assertTrue(bookmarks.none { it.url.startsWith("javascript:", true) })
    }
}
