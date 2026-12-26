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

    @Test fun javascriptSchemeIsRejected() {
        assertTrue(OmniboxResolver.resolve("javascript:alert(1)", google) is OmniboxResult.Invalid)
    }

    @Test fun fileSchemeIsRejected() {
        assertTrue(OmniboxResolver.resolve("file:///etc/passwd", google) is OmniboxResult.Invalid)
    }
}
