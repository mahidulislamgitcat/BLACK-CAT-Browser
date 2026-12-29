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

data class FindInPageResult(
    val currentMatch: Int,
    val totalMatches: Int,
    val found: Boolean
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
    fun evaluateJavaScript(script: String, callback: (String?) -> Unit) { callback(null) }
    fun stop()
    fun setActive(active: Boolean)
    fun findInPage(query: String?, forward: Boolean, callback: (FindInPageResult) -> Unit) {
        callback(FindInPageResult(0, 0, false))
    }
    fun clearFindMatches() {}
    fun saveAsPdf(callback: (Result<InputStream>) -> Unit) {
        callback(Result.failure(UnsupportedOperationException("PDF export is not supported by this engine.")))
    }
    fun printPage(callback: (Boolean) -> Unit) {
        callback(false)
    }
    fun handleBackPressed(callback: (Boolean) -> Unit) {
        callback(false)
    }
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
