package app.blackcat.browser.engine

import android.content.Context
import android.view.View
import java.io.InputStream

/** Browser core depends on this contract, never on an engine's concrete API. */
interface BrowserEngine {
    val id: String
    val displayName: String
    fun createSession(context: Context, callbacks: EngineCallbacks, privateMode: Boolean = false): BrowserEngineSession
}
/** Engine-neutral one-shot download handoff; the receiver must always close body. */
data class BrowserDownloadRequest(
    val sourceUrl: String,
    val suggestedFileName: String,
    val mimeType: String,
    val body: InputStream,
    val privateMode: Boolean = false
)

interface BrowserEngineSession {
    val view: View
    val currentUrl: String?
    val canGoBack: Boolean
    val canGoForward: Boolean
    fun loadUrl(url: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun stop()
    fun setActive(active: Boolean)
    fun destroy()
}
interface EngineCallbacks {
    fun onUrlChanged(url: String)
    fun onLoadingChanged(isLoading: Boolean)
    fun onNavigationStateChanged(canGoBack: Boolean, canGoForward: Boolean) {}
    fun onTitleChanged(title: String) {}
    fun onPageError(message: String) {}
    fun onDownloadRequested(request: BrowserDownloadRequest) {
        runCatching { request.body.close() }
    }
}
