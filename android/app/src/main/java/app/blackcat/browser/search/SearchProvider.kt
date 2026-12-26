package app.blackcat.browser.search

import android.net.Uri

interface SearchProvider {
    val id: String
    val displayName: String
    fun buildSearchUrl(query: String): String
}
class TemplateSearchProvider(
    override val id: String,
    override val displayName: String,
    private val urlTemplate: String
) : SearchProvider {
    override fun buildSearchUrl(query: String): String =
        urlTemplate.replace("{query}", Uri.encode(query.trim()))
}
