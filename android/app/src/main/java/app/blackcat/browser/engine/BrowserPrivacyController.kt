package app.blackcat.browser.engine

import android.content.Context

/** Optional privacy capabilities exposed by engines without leaking engine APIs to the UI. */
interface BrowserPrivacyController {
    /** Closes/clears the engine's persistent browsing data and reports completion. */
    fun clearAllWebsiteData(context: Context, onComplete: (Boolean) -> Unit)
}
