package app.blackcat.browser.core

import app.blackcat.browser.search.SearchProvider
import java.net.URI

sealed class OmniboxResult {
    data class Navigate(val url: String) : OmniboxResult()
    data class Search(val url: String) : OmniboxResult()
    data class Invalid(val reason: String) : OmniboxResult()
}

object OmniboxResolver {
    private val explicitScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val simpleHost = Regex(
        "^(localhost|(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}|(?:\\d{1,3}\\.){3}\\d{1,3})(:\\d{1,5})?([/?#].*)?$"
    )

    fun resolve(input: String, provider: SearchProvider): OmniboxResult {
        val value = input.trim()
        if (value.isEmpty()) return OmniboxResult.Invalid("Enter a website or search term.")

        if (!value.any { it.isWhitespace() } && simpleHost.matches(value)) {
            val url = "https://$value"
            return if (isSafeWebUrl(url)) OmniboxResult.Navigate(url)
            else OmniboxResult.Invalid("The website address or port is invalid.")
        }

        if (explicitScheme.containsMatchIn(value)) {
            val scheme = value.substringBefore(":").lowercase()
            val isWebScheme = scheme == "http" || scheme == "https"
            val hasWhitespace = value.any { it.isWhitespace() }
            // "Python: lists" contains a space, so it is a search. Only space-free input is read as an address.
            if (!isWebScheme && hasWhitespace) return OmniboxResult.Search(provider.buildSearchUrl(value))
            if (!isWebScheme) return OmniboxResult.Invalid("Only HTTP and HTTPS websites are allowed.")
            return if (isSafeWebUrl(value)) OmniboxResult.Navigate(value)
            else OmniboxResult.Invalid("Enter a valid HTTP or HTTPS website address.")
        }

        return OmniboxResult.Search(provider.buildSearchUrl(value))
    }

    private fun isSafeWebUrl(value: String): Boolean {
        if (value.length > 4096 || value.any { it.isISOControl() }) return false
        return runCatching {
            val uri = URI(value)
            val scheme = uri.scheme?.lowercase()
            val validIpv4 = uri.host?.takeIf { it.matches(Regex("(?:\\d{1,3}\\.){3}\\d{1,3}")) }
                ?.split(".")?.all { it.toIntOrNull() in 0..255 } ?: true
            (scheme == "http" || scheme == "https") &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null &&
                validIpv4 &&
                (uri.port == -1 || uri.port in 1..65535)
        }.getOrDefault(false)
    }
}
