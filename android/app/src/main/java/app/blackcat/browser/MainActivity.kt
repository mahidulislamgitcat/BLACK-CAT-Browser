package app.blackcat.browser

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast

class MainActivity : Activity() {
    private val pages = mutableListOf<WebView>()
    private var current = 0
    private lateinit var address: EditText
    private lateinit var host: FrameLayout
    private lateinit var tabsLabel: Button
    private val prefs by lazy { getSharedPreferences("blackcat", Context.MODE_PRIVATE) }
    private val home = "https://www.google.com/"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(true)
        buildChrome()
        addTab(prefs.getString("last_url", home) ?: home)
    }

    private fun buildChrome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101116.toInt())
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(6, 8, 6, 8)
            setBackgroundColor(0xFF191B23.toInt())
        }
        fun button(label: String, action: () -> Unit): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                setOnClickListener { action() }
            }
        bar.addView(button("‹") { if (active().canGoBack()) active().goBack() },
            LinearLayout.LayoutParams(42, 48))
        bar.addView(button("›") { if (active().canGoForward()) active().goForward() },
            LinearLayout.LayoutParams(42, 48))
        bar.addView(button("↻") { active().reload() }, LinearLayout.LayoutParams(42, 48))
        address = EditText(this).apply {
            singleLine = true
            textSize = 14f
            hint = "Search or enter website"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9298A8.toInt())
            setBackgroundColor(0xFF252733.toInt())
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(12, 0, 12, 0)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) { navigate(text.toString()); true } else false
            }
        }
        bar.addView(address, LinearLayout.LayoutParams(0, 48, 1f))
        bar.addView(button("＋") { addTab(home) }, LinearLayout.LayoutParams(44, 48))
        bar.addView(button("▣") { cycleTab() }, LinearLayout.LayoutParams(44, 48))
        root.addView(bar)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF15161D.toInt())
        }
        tabsLabel = button("Tab 1") { cycleTab() }
        actions.addView(tabsLabel, LinearLayout.LayoutParams(0, 42, 1f))
        actions.addView(button("★") { saveBookmark() }, LinearLayout.LayoutParams(54, 42))
        actions.addView(button("⌂") { navigate(home) }, LinearLayout.LayoutParams(54, 42))
        actions.addView(button("⋮") { showMenu() }, LinearLayout.LayoutParams(54, 42))
        root.addView(actions)
        host = FrameLayout(this).apply {
            setBackgroundColor(0xFF101116.toInt())
        }
        root.addView(host, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun createWebView(): WebView = WebView(this).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.loadsImagesAutomatically = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportMultipleWindows(false)
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (view === active()) {
                    address.setText(url)
                    tabsLabel.text = "Tab ${current + 1} / ${pages.size}"
                    prefs.edit().putString("last_url", url).apply()
                    val history = prefs.getStringSet("history", emptySet())?.toMutableSet() ?: mutableSetOf()
                    history.add(url)
                    prefs.edit().putStringSet("history", history.takeLast(100).toSet()).apply()
                }
            }
        }
        webChromeClient = WebChromeClient()
        setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                    .setMimeType(mimeType)
                    .addRequestHeader("User-Agent", userAgent)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                        android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType))
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                Toast.makeText(this@MainActivity, "Download started", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this@MainActivity, "Download could not start", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun active(): WebView = pages[current]

    private fun addTab(url: String) {
        val web = createWebView()
        pages.add(web)
        current = pages.lastIndex
        host.addView(web, LinearLayout.LayoutParams(-1, -1))
        showCurrent()
        navigate(url)
    }

    private fun showCurrent() {
        pages.forEachIndexed { index, web ->
            web.visibility = if (index == current) WebView.VISIBLE else WebView.GONE
        }
        tabsLabel.text = "Tab ${current + 1} / ${pages.size}"
        address.setText(active().url ?: "")
    }

    private fun cycleTab() {
        if (pages.size < 2) {
            Toast.makeText(this, "Only one tab is open", Toast.LENGTH_SHORT).show()
            return
        }
        current = (current + 1) % pages.size
        showCurrent()
    }

    private fun navigate(input: String) {
        val value = input.trim()
        if (value.isEmpty()) return
        val target = if (value.matches(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:.*"))) value
            else if (value.contains(".") && !value.contains(" "))
                "https://$value"
            else "https://www.google.com/search?q=" + Uri.encode(value)
        if (!target.startsWith("https://") && !target.startsWith("http://")) {
            Toast.makeText(this, "Only web URLs are supported", Toast.LENGTH_SHORT).show()
            return
        }
        active().loadUrl(target)
    }

    private fun saveBookmark() {
        val url = active().url ?: return
        val old = prefs.getStringSet("bookmarks", emptySet())?.toMutableSet() ?: mutableSetOf()
        old.add(url)
        prefs.edit().putStringSet("bookmarks", old).apply()
        Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
    }

    private fun showMenu() {
        val items = arrayOf("New tab", "Next tab", "Bookmarks", "History", "Clear browsing data")
        android.app.AlertDialog.Builder(this)
            .setTitle("BLACK CAT")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> addTab(home)
                    1 -> cycleTab()
                    2 -> showSaved("bookmarks", "Bookmarks")
                    3 -> showSaved("history", "History")
                    4 -> clearData()
                }
            }.show()
    }

    private fun showSaved(key: String, title: String) {
        val values = prefs.getStringSet(key, emptySet())?.toTypedArray() ?: emptyArray()
        if (values.isEmpty()) {
            Toast.makeText(this, "No $title yet", Toast.LENGTH_SHORT).show()
            return
        }
        android.app.AlertDialog.Builder(this).setTitle(title).setItems(values) { _, which ->
            navigate(values[which])
        }.setNegativeButton("Close", null).show()
    }

    private fun clearData() {
        prefs.edit().remove("history").remove("bookmarks").remove("last_url").apply()
        pages.forEach { it.clearCache(true) }
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
    }

    override fun onBackPressed() {
        if (active().canGoBack()) active().goBack() else if (pages.size > 1) {
            val old = pages.removeAt(current)
            host.removeView(old)
            old.destroy()
            current = (current - 1).coerceAtLeast(0)
            showCurrent()
        } else super.onBackPressed()
    }

    override fun onDestroy() {
        pages.forEach { it.stopLoading(); it.destroy() }
        pages.clear()
        super.onDestroy()
    }
}
