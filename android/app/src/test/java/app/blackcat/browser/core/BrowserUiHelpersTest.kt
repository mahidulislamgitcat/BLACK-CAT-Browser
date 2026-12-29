package app.blackcat.browser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserUiHelpersTest {
    @Test
    fun tabOverviewShowsTheActualTabCount() {
        assertEquals("Tabs (0)", TabOverviewText.title(0))
        assertEquals("Tabs (3)", TabOverviewText.title(3))
    }

    @Test
    fun regularTabLabelsUseOneBasedNumbers() {
        assertEquals("▣ Tab 1", TabOverviewText.regularTabLabel(1))
        assertEquals("▣ Tab 12", TabOverviewText.regularTabLabel(12))
    }

    @Test
    fun newerSuggestionsInvalidateOlderRequests() {
        val gate = LatestRequestGate()
        val firstRequest = gate.advance()
        assertTrue(gate.isCurrent(firstRequest))

        gate.advance()
        assertFalse(gate.isCurrent(firstRequest))

        val latestRequest = gate.advance()
        assertTrue(gate.isCurrent(latestRequest))
        assertFalse(gate.isCurrent(firstRequest))
    }
}
