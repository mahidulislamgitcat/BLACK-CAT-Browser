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
                    !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
                    (uri.port == -1 || uri.port in 1..65535)
            }.getOrDefault(false)
            if (!valid || !seenUrls.add(url)) return
            results.add(ImportedBookmark(url, anchor.text().trim().ifBlank { url }, folderPath))
        }

        fun visitList(container: Element, folderPath: List<String>, depth: Int) {
            if (depth > 128) return

            // Netscape bookmark exports frequently wrap DT/DL elements in optional P
            // elements. Keep the pending folder in this list scope while walking those
            // wrappers; recursing into each wrapper independently loses that context.
            var pendingFolder: String? = null

            fun visitNode(node: Element) {
                when (node.normalName()) {
                    "dl" -> {
                        val folderName = pendingFolder
                        pendingFolder = null
                        visitList(node, if (folderName.isNullOrBlank()) folderPath else folderPath + folderName, depth + 1)
                    }
                    "dt" -> {
                        val heading = node.children().firstOrNull { it.normalName() == "h3" }
                        if (heading != null) {
                            val name = heading.text().trim()
                            val nested = node.children().firstOrNull { it.normalName() == "dl" }
                            if (nested != null && name.isNotBlank()) {
                                visitList(nested, folderPath + name, depth + 1)
                                pendingFolder = null
                            } else {
                                pendingFolder = name.takeIf { it.isNotBlank() }
                            }
                        } else {
                            node.children().filter { it.normalName() == "a" }.forEach {
                                addAnchor(it, folderPath)
                            }
                            // Non-standard exporters sometimes nest the DL directly in a DT.
                            node.children().filter { it.normalName() == "dl" }.forEach {
                                visitList(it, folderPath, depth + 1)
                            }
                        }
                    }
                    "a" -> addAnchor(node, folderPath)
                    else -> node.children().forEach(::visitNode)
                }
            }

            container.children().forEach(::visitNode)
        }

        fun findRootLists(node: Element) {
            if (node.normalName() == "dl") {
                visitList(node, emptyList(), 0)
                return
            }
            node.children().forEach(::findRootLists)
        }

        // Start at the first DL encountered on each body branch. This handles
        // exporters that wrap the outer list in optional P/other elements.
        findRootLists(document.body())
        return results
    }
}
