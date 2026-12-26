package app.blackcat.browser.search

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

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
    override fun buildSearchUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return urlTemplate.replace("{query}", encoded)
    }
}
