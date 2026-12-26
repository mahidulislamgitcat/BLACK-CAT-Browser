package app.blackcat.browser.core

import app.blackcat.browser.search.SearchProvider

sealed class OmniboxResult {
    data class Navigate(val url: String) : OmniboxResult()
    data class Search(val url: String) : OmniboxResult()
    data class Invalid(val reason: String) : OmniboxResult()
}

object OmniboxResolver {
    private val explicitScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val simpleHost = Regex("^(localhost|(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,})(:\\d{1,5})?(/.*)?$")

    fun resolve(input: String, provider: SearchProvider): OmniboxResult {
        val value = input.trim()
        if (value.isEmpty()) return OmniboxResult.Invalid("Enter a website or search term.")
        if (explicitScheme.containsMatchIn(value)) {
            val scheme = value.substringBefore(":").lowercase()
            if (scheme != "http" && scheme != "https")
                return OmniboxResult.Invalid("Only HTTP and HTTPS websites are allowed.")
            return OmniboxResult.Navigate(value)
        }
        if (!value.contains(" ") && simpleHost.matches(value))
            return OmniboxResult.Navigate("https://$value")
        return OmniboxResult.Search(provider.buildSearchUrl(value))
    }
}
