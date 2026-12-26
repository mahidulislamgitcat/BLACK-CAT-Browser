package app.blackcat.browser

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import app.blackcat.browser.core.BrowserTab
import app.blackcat.browser.core.OmniboxResolver
import app.blackcat.browser.core.OmniboxResult
import app.blackcat.browser.data.BrowserDataStore
import app.blackcat.browser.engine.BrowserEngineRegistry
import app.blackcat.browser.engine.EngineCallbacks
import app.blackcat.browser.engine.GeckoViewEngine
import app.blackcat.browser.search.SearchProviderRegistry
import app.blackcat.browser.search.TemplateSearchProvider

/**
 * Framework One composition root:
 * UI -> browser core -> engine/search abstractions -> platform adapters.
 */
class MainActivity : Activity() {
    private val tabs = mutableListOf<BrowserTab>()
    private var activeIndex = -1
    private lateinit var addressBar: EditText
    private lateinit var pageHost: FrameLayout
    private lateinit var tabsButton: Button
    private lateinit var statusButton: Button
    private lateinit var backButton: Button
    private lateinit var forwardButton: Button
    private lateinit var engineRegistry: BrowserEngineRegistry
    private lateinit var searchRegistry: SearchProviderRegistry
    private lateinit var dataStore: BrowserDataStore
    private val settings by lazy { getSharedPreferences("blackcat_settings", MODE_PRIVATE) }
    private val homeUrl = "https://www.google.com/"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dataStore = BrowserDataStore(applicationContext)
        engineRegistry = BrowserEngineRegistry(
            engines = listOf(GeckoViewEngine()),
            defaultEngineId = settings.getString("engine_id", "gecko") ?: "gecko"
        )
        searchRegistry = SearchProviderRegistry(
            providers = listOf(
                TemplateSearchProvider("google", "Google", "https://www.google.com/search?q={query}"),
                TemplateSearchProvider("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q={query}"),
                TemplateSearchProvider("bing", "Bing", "https://www.bing.com/search?q={query}")
            ),
            defaultProviderId = settings.getString("search_provider", "google") ?: "google"
        )
        buildBrowserUi()
        openTab(settings.getString("last_url", homeUrl) ?: homeUrl)
    }

    private fun buildBrowserUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101116.toInt())
        }
        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(5, 7, 5, 7)
            setBackgroundColor(0xFF191B23.toInt())
        }

        fun actionButton(label: String, action: () -> Unit): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                minWidth = 0
                setPadding(4, 0, 4, 0)
                setOnClickListener { action() }
            }

        backButton = actionButton("‹") { activeTab()?.session?.goBack() }
        forwardButton = actionButton("›") { activeTab()?.session?.goForward() }
        navigation.addView(backButton, LinearLayout.LayoutParams(40, 48))
        navigation.addView(forwardButton, LinearLayout.LayoutParams(40, 48))
        navigation.addView(actionButton("↻") { activeTab()?.session?.reload() },
            LinearLayout.LayoutParams(40, 48))

        addressBar = EditText(this).apply {
            singleLine = true
            textSize = 14f
            hint = "Search or enter website"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9298A8.toInt())
            setBackgroundColor(0xFF252733.toInt())
            setPadding(12, 0, 12, 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEARCH) {
                    navigate(addressBar.text.toString())
                    true
                } else false
            }
        }
        navigation.addView(addressBar, LinearLayout.LayoutParams(0, 48, 1f))
        navigation.addView(actionButton("＋") { openTab(homeUrl) },
            LinearLayout.LayoutParams(42, 48))
        root.addView(navigation)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF15161D.toInt())
        }
        tabsButton = actionButton("Tabs") { showTabs() }
        controls.addView(tabsButton, LinearLayout.LayoutParams(0, 44, 1f))
        controls.addView(actionButton("★") { bookmarkCurrentPage() },
            LinearLayout.LayoutParams(48, 44))
        controls.addView(actionButton("⌂") { navigate(homeUrl) },
            LinearLayout.LayoutParams(48, 44))
        controls.addView(actionButton("⋮") { showBrowserMenu() },
            LinearLayout.LayoutParams(48, 44))
        root.addView(controls)

        statusButton = actionButton("BLACK CAT • GeckoView") { showEngineSettings() }
        statusButton.isClickable = false
        statusButton.gravity = Gravity.CENTER
        statusButton.textSize = 11f
        statusButton.setTextColor(0xFFB9C0D0.toInt())
        root.addView(statusButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 28
        ))

        pageHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF101116.toInt())
        }
        root.addView(pageHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun activeTab(): BrowserTab? = tabs.getOrNull(activeIndex)

    private fun openTab(initialUrl: String = homeUrl) {
        val engine = engineRegistry.active()
        lateinit var tab: BrowserTab
        val session = engine.createSession(this, object : EngineCallbacks {
            override fun onUrlChanged(url: String) {
                runOnUiThread {
                    tab.url = url
                    if (activeTab()?.id == tab.id) addressBar.setText(url)
                    dataStore.addHistory(url)
                    settings.edit().putString("last_url", url).apply()
                }
            }

            override fun onLoadingChanged(isLoading: Boolean) {
                runOnUiThread {
                    if (activeTab()?.id == tab.id) {
                        statusButton.text = if (isLoading) "Loading • ${engine.displayName}"
                            else "Ready • ${engine.displayName}"
                    }
                }
            }

            override fun onNavigationStateChanged(canGoBack: Boolean, canGoForward: Boolean) {
                runOnUiThread {
                    if (activeTab()?.id == tab.id) {
                        backButton.isEnabled = canGoBack
                        forwardButton.isEnabled = canGoForward
                    }
                }
            }

            override fun onPageError(message: String) {
                runOnUiThread { Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show() }
            }
        })
        tab = BrowserTab(engineId = engine.id, session = session, url = initialUrl)
        tabs.add(tab)
        activeIndex = tabs.lastIndex
        pageHost.addView(session.view, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        showActiveTab()
        session.loadUrl(initialUrl)
    }

    private fun showActiveTab() {
        tabs.forEachIndexed { index, tab ->
            val active = index == activeIndex
            tab.session.view.visibility = if (active) View.VISIBLE else View.GONE
            tab.session.setActive(active)
        }
        val tab = activeTab() ?: return
        addressBar.setText(tab.url)
        tabsButton.text = "Tab ${activeIndex + 1} / ${tabs.size}"
        val engineName = engineRegistry.available().firstOrNull { it.id == tab.engineId }?.displayName
            ?: tab.engineId
        statusButton.text = "BLACK CAT • $engineName"
        backButton.isEnabled = tab.session.canGoBack
        forwardButton.isEnabled = tab.session.canGoForward
    }

    private fun navigate(input: String) {
        when (val result = OmniboxResolver.resolve(input, searchRegistry.active())) {
            is OmniboxResult.Navigate -> activeTab()?.session?.loadUrl(result.url)
                ?: openTab(result.url)
            is OmniboxResult.Search -> activeTab()?.session?.loadUrl(result.url)
                ?: openTab(result.url)
            is OmniboxResult.Invalid ->
                Toast.makeText(this, result.reason, Toast.LENGTH_SHORT).show()
        }
    }

    private fun bookmarkCurrentPage() {
        val url = activeTab()?.url.orEmpty()
        if (url.isBlank()) {
            Toast.makeText(this, "No page to bookmark yet", Toast.LENGTH_SHORT).show()
            return
        }
        dataStore.addBookmark(url)
        Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
    }

    private fun showTabs() {
        if (tabs.isEmpty()) return
        val labels = tabs.mapIndexed { index, tab ->
            "${if (index == activeIndex) "● " else ""}${tab.title.ifBlank { tab.url.ifBlank { "New tab" } }}"
        }.toTypedArray()
        val menuItems = labels.toMutableList().apply { add("＋ New tab") }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Open tabs")
            .setItems(menuItems) { _, which ->
                if (which == tabs.size) openTab(homeUrl) else {
                    activeIndex = which
                    showActiveTab()
                }
            }
            .setNegativeButton("Close current tab") { _, _ -> closeCurrentTab() }
            .show()
    }

    private fun closeCurrentTab() {
        if (tabs.isEmpty()) return
        val removed = tabs.removeAt(activeIndex)
        pageHost.removeView(removed.session.view)
        removed.session.destroy()
        if (tabs.isEmpty()) openTab(homeUrl)
        else {
            activeIndex = activeIndex.coerceAtMost(tabs.lastIndex)
            showActiveTab()
        }
    }

    private fun showBrowserMenu() {
        val items = arrayOf(
            "New tab", "Tabs", "Bookmarks", "History",
            "Search engine", "Rendering engine", "Clear history and bookmarks"
        )
        android.app.AlertDialog.Builder(this)
            .setTitle("BLACK CAT Browser")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openTab(homeUrl)
                    1 -> showTabs()
                    2 -> showSavedItems(dataStore.bookmarks(), "Bookmarks")
                    3 -> showSavedItems(dataStore.history(), "History")
                    4 -> showSearchSettings()
                    5 -> showEngineSettings()
                    6 -> clearBrowserMetadata()
                }
            }.show()
    }

    private fun showSavedItems(items: List<String>, title: String) {
        if (items.isEmpty()) {
            Toast.makeText(this, "No $title yet", Toast.LENGTH_SHORT).show()
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, which -> navigate(items[which]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSearchSettings() {
        val providers = searchRegistry.available()
        val labels = providers.map { it.displayName }.toTypedArray()
        val selected = providers.indexOfFirst { it.id == searchRegistry.activeProviderId }.coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle("Default search engine")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val provider = providers[which]
                searchRegistry.select(provider.id)
                settings.edit().putString("search_provider", provider.id).apply()
                dialog.dismiss()
                Toast.makeText(this, "${provider.displayName} selected", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEngineSettings() {
        val engines = engineRegistry.available()
        val labels = engines.map { "${it.displayName} • Installed" }.toTypedArray()
        val selected = engines.indexOfFirst { it.id == engineRegistry.activeEngineId }.coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle("Rendering engine for new tabs")
            .setMessage("Framework One uses GeckoView now. Future engine adapters can be registered here without changing browser core.")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val engine = engines[which]
                engineRegistry.select(engine.id)
                settings.edit().putString("engine_id", engine.id).apply()
                dialog.dismiss()
                Toast.makeText(this, "${engine.displayName} selected for new tabs", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun clearBrowserMetadata() {
        dataStore.clearBrowserMetadata()
        Toast.makeText(this, "History and bookmarks cleared. Website cookies and cache are unchanged.", Toast.LENGTH_LONG).show()
    }

    @Deprecated("Use system back navigation")
    override fun onBackPressed() {
        val tab = activeTab()
        when {
            tab == null -> super.onBackPressed()
            tab.session.canGoBack -> tab.session.goBack()
            tabs.size > 1 -> closeCurrentTab()
            else -> super.onBackPressed()
        }
    }

    override fun onDestroy() {
        tabs.forEach { it.session.stop(); it.session.destroy() }
        tabs.clear()
        super.onDestroy()
    }
}
