package app.blackcat.browser

import app.blackcat.browser.data.ImportedBookmark
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Parser for the Netscape bookmark HTML format used by browsers.
 * Jsoup repairs common malformed markup and decodes named and numeric entities.
 */
internal object BookmarkHtmlParser {
    fun parse(html: String): List<ImportedBookmark> {
        val document = Jsoup.parse(html)
        val results = mutableListOf<ImportedBookmark>()
        val seenUrls = mutableSetOf<String>()

        fun addAnchor(anchor: Element, folderPath: List<String>) {
            val url = anchor.attr("href").trim()
            val valid = runCatching {
                val uri = URI(url)
                (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
                    !uri.host.isNullOrBlank() && uri.rawUserInfo == null
            }.getOrDefault(false)
            if (!valid || !seenUrls.add(url)) return
            val title = anchor.text().trim().ifBlank { url }
            results.add(ImportedBookmark(url, title, folderPath))
        }

        fun visit(container: Element, folderPath: List<String>, depth: Int = 0) {
            // Malformed imports must not be able to cause unbounded recursive traversal.
            if (depth > 128) return
            val children = container.children()
            var pendingFolder: String? = null
            var index = 0

            while (index < children.size) {
                val child = children[index]
                when (child.normalName()) {
                    "dt" -> {
                        val heading = child.children().firstOrNull { it.normalName() == "h3" }
                        if (heading != null) {
                            val folderName = heading.text().trim()
                            val nestedList = child.children().firstOrNull { it.normalName() == "dl" }
                            if (nestedList != null && folderName.isNotBlank()) {
                                visit(nestedList, folderPath + folderName, depth + 1)
                            } else {
                                pendingFolder = folderName.takeIf { it.isNotBlank() }
                            }
                        } else {
                            child.children().filter { it.normalName() == "a" }.forEach {
                                addAnchor(it, folderPath)
                            }
                            // Some exporters put anchor elements directly below a DT wrapper.
                            child.select("> a[href]").forEach { addAnchor(it, folderPath) }
                        }
                    }
                    "dl" -> {
                        val folderName = pendingFolder
                        pendingFolder = null
                        visit(child, if (folderName == null) folderPath else folderPath + folderName, depth + 1)
                    }
                    "a" -> addAnchor(child, folderPath)
                    else -> {
                        if (child.children().isNotEmpty()) visit(child, folderPath, depth + 1)
                    }
                }
                index++
            }
        }

        visit(document.body(), emptyList())
        return results
    }
}
