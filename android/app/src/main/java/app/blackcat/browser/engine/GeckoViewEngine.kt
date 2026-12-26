package app.blackcat.browser.engine

import android.content.Context
import android.view.ViewGroup
import app.blackcat.browser.core.DownloadFileName
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse

/** Gecko owns page rendering; the browser core sees only BrowserEngineSession. */
class GeckoViewEngine : BrowserEngine {
    override val id = "gecko"
    override val displayName = "GeckoView (Mozilla Gecko)"

    companion object {
        @Volatile private var sharedRuntime: GeckoRuntime? = null
        private fun runtime(context: Context): GeckoRuntime =
            sharedRuntime ?: synchronized(this) {
                sharedRuntime ?: GeckoRuntime.create(context.applicationContext).also { sharedRuntime = it }
            }
    }

    override fun createSession(context: Context, callbacks: EngineCallbacks): BrowserEngineSession =
        GeckoViewSession(context, runtime(context), callbacks)
}

private class GeckoViewSession(
    context: Context,
    runtime: GeckoRuntime,
    private val callbacks: EngineCallbacks
) : BrowserEngineSession {
    private val geckoView = GeckoView(context)
    private val session = GeckoSession()
    private var lastUrl: String? = null
    private var backAvailable = false
    private var forwardAvailable = false
    private var destroyed = false

    init {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                backAvailable = canGoBack
                callbacks.onNavigationStateChanged(backAvailable, forwardAvailable)
            }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                forwardAvailable = canGoForward
                callbacks.onNavigationStateChanged(backAvailable, forwardAvailable)
            }
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                lastUrl = url
                callbacks.onUrlChanged(url)
                callbacks.onLoadingChanged(true)
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                callbacks.onLoadingChanged(false)
                if (!success) callbacks.onPageError("The page could not be loaded.")
            }
        }
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank()) callbacks.onTitleChanged(title)
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                val body = response.body
                if (body == null) {
                    callbacks.onPageError("The download response did not contain a file.")
                    return
                }
                response.setReadTimeoutMillis(DOWNLOAD_READ_TIMEOUT_MS)
                val contentType = response.headers.entries
                    .firstOrNull { it.key.equals("content-type", ignoreCase = true) }
                    ?.value?.substringBefore(';')?.trim()
                    ?.takeIf { it.contains('/') }
                    ?: "application/octet-stream"
                val disposition = response.headers.entries
                    .firstOrNull { it.key.equals("content-disposition", ignoreCase = true) }
                    ?.value
                val fileName = DownloadFileName.fromResponse(response.uri, disposition, contentType)
                callbacks.onDownloadRequested(
                    BrowserDownloadRequest(response.uri, fileName, contentType, body)
                )
            }
        }

        session.open(runtime)
        geckoView.setSession(session)
        geckoView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    override val view get() = geckoView
    override val currentUrl: String? get() = lastUrl
    override val canGoBack: Boolean get() = backAvailable
    override val canGoForward: Boolean get() = forwardAvailable
    override fun loadUrl(url: String) { if (!destroyed) session.loadUri(url) }
    override fun goBack() { if (!destroyed) session.goBack() }
    override fun goForward() { if (!destroyed) session.goForward() }
    override fun reload() { if (!destroyed) session.reload() }
    override fun stop() { if (!destroyed) session.stop() }
    override fun setActive(active: Boolean) { if (!destroyed) session.setActive(active) }
    override fun destroy() {
        if (destroyed) return
        destroyed = true
        session.close()
    }
    
    companion object {
        private const val DOWNLOAD_READ_TIMEOUT_MS = 10 * 60 * 1000L
    }
}
