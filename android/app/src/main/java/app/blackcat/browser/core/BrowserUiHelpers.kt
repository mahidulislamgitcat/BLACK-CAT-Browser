package app.blackcat.browser.core

import java.util.concurrent.atomic.AtomicLong

/** Formats tab-overview labels without leaking Kotlin interpolation syntax into the UI. */
internal object TabOverviewText {
    fun title(tabCount: Int): String {
        require(tabCount >= 0) { "Tab count cannot be negative." }
        return "Tabs ($tabCount)"
    }

    /** [oneBasedIndex] is the displayed, one-based tab number. */
    fun regularTabLabel(oneBasedIndex: Int): String {
        require(oneBasedIndex > 0) { "Tab numbers start at one." }
        return "▣ Tab $oneBasedIndex"
    }
}

/** Thread-safe generation gate for dropping stale asynchronous suggestion responses. */
internal class LatestRequestGate {
    private val generation = AtomicLong(0)

    fun advance(): Long = generation.incrementAndGet()

    fun isCurrent(token: Long): Boolean = generation.get() == token
}
