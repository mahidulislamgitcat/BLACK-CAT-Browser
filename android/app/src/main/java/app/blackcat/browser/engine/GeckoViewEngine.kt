package app.blackcat.browser.engine

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.print.PrintManager
import android.view.ViewGroup
import app.blackcat.browser.core.DownloadFileName
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebResponse
import java.io.InputStream
import java.io.IOException

/** Gecko owns page rendering; the browser core sees only BrowserEngineSession. */
class GeckoViewEngine : BrowserEngine, BrowserPrivacyController {
    override val id = "gecko"
    override val displayName = "GeckoView (Mozilla Gecko)"

    companion object {
        @Volatile private var sharedRuntime: GeckoRuntime? = null

        private fun runtime(context: Context): GeckoRuntime =
            sharedRuntime ?: synchronized(this) {
                sharedRuntime ?: GeckoRuntime.create(context.applicationContext).also {
                    sharedRuntime = it
                }
            }
    }

    override fun createSession(
        context: Context,
        callbacks: EngineCallbacks,
        privateMode: Boolean
    ): BrowserEngineSession =
        GeckoViewSession(context, runtime(context), callbacks, privateMode)

    override fun clearAllWebsiteData(context: Context, onComplete: (Boolean) -> Unit) {
        runCatching {
            runtime(context).getStorageController()
                .clearData(StorageController.ClearFlags.ALL)
                .accept(
                    { onComplete(true) },
                    { onComplete(false) }
                )
        }.onFailure { onComplete(false) }
    }
}

private class GeckoViewSession(
    private val context: Context,
    private val runtime: GeckoRuntime,
    private val callbacks: EngineCallbacks,
    private val privateMode: Boolean
) : BrowserEngineSession {
    private val geckoView = GeckoView(context)
    private val session = GeckoSession(
        GeckoSessionSettings.Builder()
            .usePrivateMode(privateMode)
            .useTrackingProtection(true)
            .build()
    )
    private var lastUrl: String = "about:blank"
    private var recoveredContentCrash = false
    private var backAvailable = false
    private var forwardAvailable = false
    private var destroyed = false

    init {
        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onAndroidPermissionsRequest(
                session: GeckoSession,
                permissions: Array<out String>?,
                callback: GeckoSession.PermissionDelegate.Callback
            ) {
                callback.reject()
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback
            ) {
                callback.reject()
            }

            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int> {
                if (perm.permission != GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION) {
                    return GeckoResult.fromValue(
                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                    )
                }

                val origin = runCatching { Uri.parse(perm.uri).host }.getOrNull() ?: perm.uri
                val result = GeckoResult<Int>()
                runCatching {
                    val dialog = AlertDialog.Builder(context)
                        .setTitle("Allow notifications?")
                        .setMessage("$origin wants to show website notifications.")
                        .setPositiveButton("Allow") { _, _ ->
                            result.complete(
                                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                            )
                        }
                        .setNegativeButton("Block") { _, _ ->
                            result.complete(
                                GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                            )
                        }
                        .create()
                    dialog.setOnCancelListener {
                        result.complete(
                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                        )
                    }
                    dialog.show()
                }.onFailure {
                    result.complete(
                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                    )
                }
                return result
            }
        }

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
                if (success) recoveredContentCrash = false
                else callbacks.onPageError("The page could not be loaded.")
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank()) callbacks.onTitleChanged(title)
            }

            override fun onCrash(session: GeckoSession) {
                recoverAfterContentProcessExit("The webpage process crashed.")
            }

            override fun onKill(session: GeckoSession) {
                recoverAfterContentProcessExit("The webpage process was stopped by Android.")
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
                val fileName = DownloadFileName.fromResponse(
                    response.uri,
                    disposition,
                    contentType
                )
                callbacks.onDownloadRequested(
                    BrowserDownloadRequest(
                        sourceUrl = response.uri,
                        suggestedFileName = fileName,
                        mimeType = contentType,
                        body = body,
                        privateMode = privateMode
                    )
                )
            }
        }

        session.open(runtime)
        geckoView.setSession(session)
        geckoView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    override val view get() = geckoView
    override val currentUrl: String? get() = lastUrl
    override val canGoBack: Boolean get() = backAvailable
    override val canGoForward: Boolean get() = forwardAvailable

    private fun recoverAfterContentProcessExit(reason: String) {
        if (destroyed) return
        callbacks.onLoadingChanged(false)
        if (recoveredContentCrash) {
            callbacks.onPageError(reason + " The page process stopped again. Close this tab or reload it manually.")
            return
        }
        recoveredContentCrash = true
        val restoreUrl = lastUrl
        runCatching {
            runCatching { geckoView.releaseSession() }
            session.open(runtime)
            geckoView.setSession(session)
            session.loadUri(restoreUrl)
        }.onSuccess {
            callbacks.onPageError(reason + " BLACK CAT is restoring this page.")
        }.onFailure { error ->
            callbacks.onPageError("The webpage process could not be restarted: " + (error.localizedMessage ?: "unknown error"))
        }
    }

    override fun loadUrl(url: String) {
        if (destroyed) return
        lastUrl = url
        session.loadUri(url)
    }

    override fun goBack() { if (!destroyed && session.isOpen) runCatching { session.goBack() } }
    override fun goForward() { if (!destroyed && session.isOpen) runCatching { session.goForward() } }
    override fun reload() { if (!destroyed && session.isOpen) runCatching { session.reload() } }
    override fun evaluateJavaScript(script: String, callback: (String?) -> Unit) {
        // GeckoView intentionally does not expose arbitrary page JavaScript execution
        // to embedders. Use a built-in WebExtension for page-content features instead.
        // Returning null keeps callers fail-safe rather than relying on test-only APIs.
        callback(null)
    }
    override fun stop() { if (!destroyed && session.isOpen) runCatching { session.stop() } }
    override fun setActive(active: Boolean) {
        if (!destroyed && session.isOpen) runCatching { session.setActive(active) }
    }

    override fun findInPage(
        query: String?,
        forward: Boolean,
        callback: (FindInPageResult) -> Unit
    ) {
        if (destroyed) {
            callback(FindInPageResult(0, 0, false))
            return
        }
        val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else 0
        session.finder.find(query, flags).accept(
            { result ->
                callback(FindInPageResult(result?.current ?: 0, result?.total ?: 0, result?.found ?: false))
            },
            { callback(FindInPageResult(0, 0, false)) }
        )
    }

    override fun clearFindMatches() {
        if (!destroyed) session.finder.clear()
    }

    override fun saveAsPdf(callback: (Result<InputStream>) -> Unit) {
        if (destroyed) {
            callback(Result.failure(IllegalStateException("The tab is closed.")))
            return
        }
        session.saveAsPdf().accept(
            { stream ->
                if (stream != null) callback(Result.success(stream))
                else callback(Result.failure(IOException("GeckoView returned an empty PDF stream.")))
            },
            { error -> callback(Result.failure(error ?: IOException("PDF export failed."))) }
        )
    }

    override fun printPage(callback: (Boolean) -> Unit) {
        if (destroyed) {
            callback(false)
            return
        }
        session.saveAsPdf().accept(
            { pdfStream ->
                val pdfBytes = pdfStream?.let { stream -> runCatching { stream.use { it.readBytes() } }.getOrNull() }
                if (pdfBytes == null) {
                    callback(false)
                } else {
                    geckoView.post {
                        try {
                            val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                            if (manager == null) {
                                pdfBytes.fill(0)
                                callback(false)
                            } else {
                                manager.print(
                                    "BLACK CAT Browser page",
                                    PdfStreamPrintAdapter("black-cat-page.pdf", pdfBytes),
                                    null
                                )
                                callback(true)
                            }
                        } catch (_: Exception) {
                            pdfBytes.fill(0)
                            callback(false)
                        }
                    }
                }
            },
            { callback(false) }
        )
    }

    override fun handleBackPressed(callback: (Boolean) -> Unit) {
        if (destroyed) {
            callback(false)
            return
        }
        session.processBackPressed().accept(
            { handled -> callback(handled ?: false) },
            { callback(false) }
        )
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        runCatching { geckoView.releaseSession() }
        if (session.isOpen) runCatching { session.close() }
    }

    companion object {
        private const val DOWNLOAD_READ_TIMEOUT_MS = 10 * 60 * 1000L
    }
}
