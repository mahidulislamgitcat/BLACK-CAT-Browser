package app.blackcat.browser.core

import app.blackcat.browser.search.TemplateSearchProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniboxResolverTest {
    private val google = TemplateSearchProvider(
        "google", "Google", "https://www.google.com/search?q={query}"
    )

    @Test fun domainIsNavigatedTo() {
        assertEquals(
            OmniboxResult.Navigate("https://example.com"),
            OmniboxResolver.resolve("example.com", google)
        )
    }

    @Test fun explicitHttpsIsPreserved() {
        assertEquals(
            OmniboxResult.Navigate("https://example.com/path"),
            OmniboxResolver.resolve("https://example.com/path", google)
        )
    }

    @Test fun plainTextUsesSelectedSearchProvider() {
        val result = OmniboxResolver.resolve("black cat browser", google)
        assertTrue(result is OmniboxResult.Search)
        assertEquals(
            "https://www.google.com/search?q=black+cat+browser",
            (result as OmniboxResult.Search).url
        )
    }

    @Test fun additionalSearchEnginesEncodeQueriesCorrectly() {
        val providers = listOf(
            TemplateSearchProvider("yahoo", "Yahoo", "https://search.yahoo.com/search?p={query}"),
            TemplateSearchProvider("ecosia", "Ecosia", "https://www.ecosia.org/search?q={query}"),
            TemplateSearchProvider("brave", "Brave Search", "https://search.brave.com/search?q={query}"),
            TemplateSearchProvider("startpage", "Startpage", "https://www.startpage.com/sp/search?query={query}"),
            TemplateSearchProvider("qwant", "Qwant", "https://www.qwant.com/?q={query}"),
            TemplateSearchProvider("mojeek", "Mojeek", "https://www.mojeek.com/search?q={query}"),
            TemplateSearchProvider("yandex", "Yandex", "https://yandex.com/search/?text={query}")
        )
        providers.forEach { provider ->
            assertTrue(provider.buildSearchUrl("black cat").contains("black+cat"))
        }
        assertEquals(
            "https://search.brave.com/search?q=black+cat",
            providers.first { it.id == "brave" }.buildSearchUrl("black cat")
        )
    }

    @Test fun javascriptSchemeIsRejected() {
        assertTrue(OmniboxResolver.resolve("javascript:alert(1)", google) is OmniboxResult.Invalid)
    }

    @Test fun fileSchemeIsRejected() {
        assertTrue(OmniboxResolver.resolve("file:///etc/passwd", google) is OmniboxResult.Invalid)
    }

    @Test fun unsupportedSchemesAreRejectedInsteadOfSearched() {
        assertTrue(OmniboxResolver.resolve("ftp://example.com/file", google) is OmniboxResult.Invalid)
        assertTrue(OmniboxResolver.resolve("intent://example.com", google) is OmniboxResult.Invalid)
        assertTrue(OmniboxResolver.resolve("data:text/html,hello", google) is OmniboxResult.Invalid)
    }

    @Test fun colonAfterWordsWithSpaceIsSearched() {
        val result = OmniboxResolver.resolve("Python: list comprehensions", google)
        assertTrue(result is OmniboxResult.Search)
    }

    @Test fun malformedHttpAddressesAreRejected() {
        assertTrue(OmniboxResolver.resolve("https://", google) is OmniboxResult.Invalid)
        assertTrue(OmniboxResolver.resolve("http://user:password@example.com", google) is OmniboxResult.Invalid)
        assertTrue(OmniboxResolver.resolve("https://example.com:99999", google) is OmniboxResult.Invalid)
        assertTrue(OmniboxResolver.resolve("https://127.0.0.999", google) is OmniboxResult.Invalid)
    }

    @Test fun localAndIpv4HostsAreRecognized() {
        assertEquals(
            OmniboxResult.Navigate("https://localhost:8080"),
            OmniboxResolver.resolve("localhost:8080", google)
        )
        assertEquals(
            OmniboxResult.Navigate("https://192.168.1.20"),
            OmniboxResolver.resolve("192.168.1.20", google)
        )
    }
}
