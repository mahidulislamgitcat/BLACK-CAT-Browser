package app.blackcat.browser

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.InputType
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.TextView
import app.blackcat.browser.core.BrowserTab
import app.blackcat.browser.core.OmniboxResolver
import app.blackcat.browser.core.OmniboxResult
import app.blackcat.browser.data.BrowserDataStore
import app.blackcat.browser.data.EncryptedBrowserBackup
import app.blackcat.browser.data.DownloadRecord
import app.blackcat.browser.data.OpenTabRecord
import app.blackcat.browser.engine.BrowserDownloadRequest
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.ArrayDeque
import java.util.concurrent.Executors
import app.blackcat.browser.engine.BrowserEngineRegistry
import app.blackcat.browser.engine.BrowserPrivacyController
import app.blackcat.browser.engine.EngineCallbacks
import app.blackcat.browser.engine.GeckoViewEngine
import app.blackcat.browser.search.SearchProviderRegistry
import app.blackcat.browser.search.TemplateSearchProvider

/**
 * Framework One composition root:
 * UI -> browser core -> engine/search abstractions -> platform adapters.
 */
class MainActivity : ComponentActivity() {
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
    private val downloadQueue = ArrayDeque<BrowserDownloadRequest>()
    private var awaitingSaveLocation: BrowserDownloadRequest? = null
    private var awaitingPdfStream: InputStream? = null
    private var awaitingBackupBytes: ByteArray? = null
    private var pendingImportPassphrase: CharArray? = null
    private val downloadExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBrowserBackPressed()
            }
        })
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
        restoreOpenTabs()
    }

    private fun buildBrowserUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101116.toInt())
        }

        // Targeting Android 15/16 enforces edge-to-edge system bars.
        // Pad browser chrome and page content away from status, navigation and cutout areas.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                systemBars.bottom
            )
            insets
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

        backButton = actionButton("‹") { activeTab()?.session?.goBack() }.apply {
            contentDescription = "Go back"
        }
        forwardButton = actionButton("›") { activeTab()?.session?.goForward() }.apply {
            contentDescription = "Go forward"
        }
        navigation.addView(backButton, LinearLayout.LayoutParams(40, 48))
        navigation.addView(forwardButton, LinearLayout.LayoutParams(40, 48))
        navigation.addView(
            actionButton("↻") { activeTab()?.session?.reload() }.apply {
                contentDescription = "Reload page"
            },
            LinearLayout.LayoutParams(40, 48)
        )

        addressBar = EditText(this).apply {
            contentDescription = "Address and search bar"
            setSingleLine(true)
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
        navigation.addView(
            actionButton("＋") { openTab(homeUrl) }.apply {
                contentDescription = "Open new tab"
            },
            LinearLayout.LayoutParams(42, 48)
        )
        root.addView(navigation)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF15161D.toInt())
        }
        tabsButton = actionButton("Tabs") { showTabs() }.apply {
            contentDescription = "Show open tabs"
        }
        controls.addView(tabsButton, LinearLayout.LayoutParams(0, 44, 1f))
        controls.addView(
            actionButton("★") { bookmarkCurrentPage() }.apply {
                contentDescription = "Bookmark current page"
            },
            LinearLayout.LayoutParams(48, 44)
        )
        controls.addView(
            actionButton("⌂") { navigate(homeUrl) }.apply {
                contentDescription = "Go to home page"
            },
            LinearLayout.LayoutParams(48, 44)
        )
        controls.addView(
            actionButton("⋮") { showBrowserMenu() }.apply {
                contentDescription = "Browser menu"
            },
            LinearLayout.LayoutParams(48, 44)
        )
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

    private fun restoreOpenTabs() {
        val savedTabs = dataStore.openTabs()
        if (savedTabs.isEmpty()) {
            openTab(settings.getString("last_url", homeUrl) ?: homeUrl)
            return
        }
        // Restoring every page at once can exhaust memory on low-end phones, so only the
        // selected tab loads now. Other tabs load the first time the user switches to them.
        val selected = savedTabs.indexOfFirst { it.isSelected }
        for ((index, saved) in savedTabs.take(MAX_OPEN_TABS).withIndex()) {
            if (!openTab(saved.url, initialTitle = saved.title, loadNow = index == selected)) break
        }
        if (tabs.isEmpty()) return
        activeIndex = selected.takeIf { it in tabs.indices } ?: tabs.lastIndex
        showActiveTab()
    }

    /** Creates an engine session before publishing its tab and guards early callbacks. */
    private fun openTab(
        initialUrl: String = homeUrl,
        privateMode: Boolean = false,
        initialTitle: String = "New tab",
        loadNow: Boolean = true
    ): Boolean {
        if (tabs.size >= MAX_OPEN_TABS) {
            Toast.makeText(this, "You can keep up to $MAX_OPEN_TABS tabs open.", Toast.LENGTH_LONG).show()
            return false
        }

        val engine = engineRegistry.active()
        var tab: BrowserTab? = null
        val callbacks = object : EngineCallbacks {
            override fun onUrlChanged(url: String) {
                val target = tab ?: return
                runOnUiThreadIfAlive {
                    if (tabs.none { it.id == target.id }) return@runOnUiThreadIfAlive
                    target.url = url
                    if (activeTab()?.id == target.id) addressBar.setText(url)
                    if (!target.isPrivate) {
                        dataStore.addHistory(url)
                        if (activeTab()?.id == target.id) settings.edit().putString("last_url", url).apply()
                        persistOpenTabs()
                    }
                }
            }

            override fun onLoadingChanged(isLoading: Boolean) {
                val target = tab ?: return
                runOnUiThreadIfAlive {
                    if (tabs.any { it.id == target.id } && activeTab()?.id == target.id) {
                        statusButton.text = if (isLoading) "Loading • " + engine.displayName
                            else "Ready • " + engine.displayName
                    }
                }
            }

            override fun onNavigationStateChanged(canGoBack: Boolean, canGoForward: Boolean) {
                val target = tab ?: return
                runOnUiThreadIfAlive {
                    if (tabs.any { it.id == target.id } && activeTab()?.id == target.id) {
                        backButton.isEnabled = canGoBack
                        forwardButton.isEnabled = canGoForward
                    }
                }
            }

            override fun onTitleChanged(title: String) {
                val target = tab ?: return
                runOnUiThreadIfAlive {
                    if (tabs.none { it.id == target.id }) return@runOnUiThreadIfAlive
                    target.title = title
                    if (!target.isPrivate) persistOpenTabs()
                    if (activeTab()?.id == target.id) {
                        tabsButton.text = (if (target.isPrivate) "Private • " else "") +
                            "Tab " + (activeIndex + 1) + " / " + tabs.size + " • " + title.take(24)
                    }
                }
            }

            override fun onDownloadRequested(request: BrowserDownloadRequest) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) runCatching { request.body.close() }
                    else enqueueDownload(request)
                }
            }

            override fun onPageError(message: String) {
                runOnUiThreadIfAlive {
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                }
            }
        }

        val session = try {
            engine.createSession(this, callbacks, privateMode = privateMode)
        } catch (error: Exception) {
            showEngineStartupError(error, initialUrl)
            return false
        } catch (error: LinkageError) {
            showEngineStartupError(error, initialUrl)
            return false
        }

        val createdTab = BrowserTab(
            engineId = engine.id,
            session = session,
            url = initialUrl,
            isPrivate = privateMode,
            title = initialTitle,
            loaded = loadNow
        )
        tab = createdTab
        tabs.add(createdTab)
        activeIndex = tabs.lastIndex
        pageHost.addView(session.view, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        if (!loadNow) {
            // Deferred restore: keep this session hidden and idle; restoreOpenTabs() finishes the layout.
            session.view.visibility = View.GONE
            session.setActive(false)
            return true
        }
        showActiveTab()
        persistOpenTabs()

        return try {
            session.loadUrl(initialUrl)
            true
        } catch (error: RuntimeException) {
            tabs.remove(createdTab)
            pageHost.removeView(session.view)
            runCatching { session.destroy() }
            activeIndex = if (tabs.isEmpty()) -1 else activeIndex.coerceAtMost(tabs.lastIndex)
            persistOpenTabs()
            if (tabs.isNotEmpty()) showActiveTab()
            showEngineStartupError(error, initialUrl)
            false
        } catch (error: LinkageError) {
            tabs.remove(createdTab)
            pageHost.removeView(session.view)
            runCatching { session.destroy() }
            activeIndex = if (tabs.isEmpty()) -1 else activeIndex.coerceAtMost(tabs.lastIndex)
            persistOpenTabs()
            if (tabs.isNotEmpty()) showActiveTab()
            showEngineStartupError(error, initialUrl)
            false
        }
    }

    private fun runOnUiThreadIfAlive(action: () -> Unit) {
        if (isFinishing || isDestroyed) return
        runOnUiThread {
            if (!isFinishing && !isDestroyed) action()
        }
    }

    private fun showEngineStartupError(error: Throwable, retryUrl: String) {
        Log.e(TAG, "GeckoView could not start for URL: " + retryUrl, error)
        statusButton.text = "Browser engine unavailable"
        if (tabs.isNotEmpty()) {
            if (activeTab() != null) showActiveTab()
            Toast.makeText(this, "The browser engine could not open a new tab.", Toast.LENGTH_LONG).show()
            return
        }
        pageHost.removeAllViews()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 24, 32, 24)
        }
        val message = TextView(this).apply {
            text = "BLACK CAT could not start the browser engine.\n\nYour saved tabs are safe. Check the app log for the technical error, then try again."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
        }
        val retry = Button(this).apply {
            text = "Retry browser startup"
            isAllCaps = false
            setOnClickListener {
                // Drop the error panel first; a successful retry would otherwise leave it behind the new view.
                pageHost.removeAllViews()
                openTab(retryUrl)
            }
        }
        panel.addView(message, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        panel.addView(retry, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 20 })
        pageHost.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun showActiveTab() {
        tabs.forEachIndexed { index, tab ->
            val active = index == activeIndex
            tab.session.view.visibility = if (active) View.VISIBLE else View.GONE
            tab.session.setActive(active)
        }
        val tab = activeTab() ?: return
        if (!tab.loaded) {
            tab.loaded = true
            runCatching { tab.session.loadUrl(tab.url) }.onFailure { error ->
                showEngineStartupError(error, tab.url)
            }
        }
        addressBar.setText(tab.url)
        addressBar.hint = if (tab.isPrivate) "Private browsing" else "Search or enter website"
        tabsButton.text = "${if (tab.isPrivate) "Private • " else ""}Tab ${activeIndex + 1} / ${tabs.size}"
        val engineName = engineRegistry.available().firstOrNull { it.id == tab.engineId }?.displayName
            ?: tab.engineId
        statusButton.text = "BLACK CAT • $engineName"
        backButton.isEnabled = tab.session.canGoBack
        forwardButton.isEnabled = tab.session.canGoForward
        persistOpenTabs()
    }

    private fun persistOpenTabs() {
        if (!::dataStore.isInitialized || tabs.isEmpty()) {
            if (::dataStore.isInitialized) dataStore.saveOpenTabs(emptyList())
            return
        }
        val persistentTabs = tabs.filterNot { it.isPrivate }
        if (persistentTabs.isEmpty()) {
            dataStore.saveOpenTabs(emptyList())
            return
        }
        val activePersistent = tabs.take(activeIndex + 1)
            .lastOrNull { !it.isPrivate }
            ?: persistentTabs.last()
        dataStore.saveOpenTabs(
            persistentTabs.map { tab ->
                OpenTabRecord(
                    url = tab.url,
                    title = tab.title,
                    isSelected = tab.id == activePersistent.id
                )
            }
        )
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
        val currentTab = activeTab()
        if (currentTab?.isPrivate == true) {
            Toast.makeText(this, "Bookmarks are disabled in private tabs.", Toast.LENGTH_SHORT).show()
            return
        }
        val url = currentTab?.url.orEmpty()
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
            "${if (index == activeIndex) "● " else ""}${if (tab.isPrivate) "Private • " else ""}${tab.title.ifBlank { tab.url.ifBlank { "New tab" } }}"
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
        val index = activeIndex.coerceIn(tabs.indices)
        val removed = tabs.removeAt(index)
        pageHost.removeView(removed.session.view)
        runCatching { removed.session.stop() }
        runCatching { removed.session.destroy() }
        if (tabs.isEmpty()) {
            activeIndex = -1
            openTab(homeUrl)
        } else {
            activeIndex = index.coerceAtMost(tabs.lastIndex)
            showActiveTab()
        }
        persistOpenTabs()
    }

    private fun showBrowserMenu() {
        val items = arrayOf(
            "New tab", "New private tab", "Tabs", "Bookmarks", "History", "Downloads",
            "Find in page", "Save page as PDF", "Print page",
            "Export encrypted backup", "Import encrypted backup",
            "Search engine", "Rendering engine", "Clear all browsing data"
        )
        android.app.AlertDialog.Builder(this)
            .setTitle("BLACK CAT Browser")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openTab(homeUrl)
                    1 -> openTab(homeUrl, privateMode = true)
                    2 -> showTabs()
                    3 -> showSavedItems(dataStore.bookmarks(), "Bookmarks")
                    4 -> showSavedItems(dataStore.history(), "History")
                    5 -> showDownloads()
                    6 -> showFindInPage()
                    7 -> saveCurrentPageAsPdf()
                    8 -> printCurrentPage()
                    9 -> showBackupExportDialog()
                    10 -> showBackupImportDialog()
                    11 -> showSearchSettings()
                    12 -> showEngineSettings()
                    13 -> confirmClearAllBrowsingData()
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

    private fun showDownloads() {
        val records = dataStore.downloads()
        if (records.isEmpty()) {
            Toast.makeText(this, "No downloads yet", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = records.map { "${it.fileName} • ${formatBytes(it.sizeBytes)}" }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Downloads")
            .setItems(labels) { _, which -> openDownloadedFile(records[which]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openDownloadedFile(record: DownloadRecord) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(record.contentUri), record.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No app can open this file type.", Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, "File access has expired. Save the file again.", Toast.LENGTH_LONG).show()
        }
    }

    private fun enqueueDownload(request: BrowserDownloadRequest) {
        if (downloadQueue.size >= MAX_QUEUED_DOWNLOADS) {
            runCatching { request.body.close() }
            Toast.makeText(this, "Too many downloads are waiting. Try again later.", Toast.LENGTH_LONG).show()
            return
        }
        downloadQueue.addLast(request)
        launchNextDownloadPicker()
    }

    private fun launchNextDownloadPicker() {
        if (awaitingSaveLocation != null || downloadQueue.isEmpty()) return
        val request = downloadQueue.removeFirst()
        awaitingSaveLocation = request
        val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = request.mimeType
            putExtra(Intent.EXTRA_TITLE, request.suggestedFileName)
        }
        try {
            startActivityForResult(picker, REQUEST_SAVE_DOWNLOAD)
        } catch (_: ActivityNotFoundException) {
            awaitingSaveLocation = null
            runCatching { request.body.close() }
            Toast.makeText(this, "No file picker is available on this device.", Toast.LENGTH_LONG).show()
            launchNextDownloadPicker()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SAVE_PDF) {
            val stream = awaitingPdfStream
            awaitingPdfStream = null
            val destination = if (resultCode == RESULT_OK) data?.data else null
            if (stream == null) {
                Toast.makeText(this, "PDF export was interrupted.", Toast.LENGTH_SHORT).show()
            } else if (destination == null) {
                runCatching { stream.close() }
                Toast.makeText(this, "PDF save cancelled.", Toast.LENGTH_SHORT).show()
            } else {
                copyPdfToUri(stream, destination)
            }
            return
        }
        if (requestCode == REQUEST_EXPORT_BACKUP) {
            val bytes = awaitingBackupBytes
            awaitingBackupBytes = null
            val destination = if (resultCode == RESULT_OK) data?.data else null
            if (bytes == null) {
                Toast.makeText(this, "Backup export was interrupted.", Toast.LENGTH_SHORT).show()
            } else if (destination == null) {
                bytes.fill(0)
                Toast.makeText(this, "Backup export cancelled.", Toast.LENGTH_SHORT).show()
            } else {
                copyBackupBytesToUri(bytes, destination)
            }
            return
        }
        if (requestCode == REQUEST_IMPORT_BACKUP) {
            val passphrase = pendingImportPassphrase
            pendingImportPassphrase = null
            val source = if (resultCode == RESULT_OK) data?.data else null
            if (passphrase == null || source == null) {
                passphrase?.fill(0.toChar())
                Toast.makeText(this, "Backup import cancelled.", Toast.LENGTH_SHORT).show()
            } else {
                importEncryptedBackup(source, passphrase)
            }
            return
        }
        if (requestCode != REQUEST_SAVE_DOWNLOAD) return

        val request = awaitingSaveLocation
        awaitingSaveLocation = null
        val destination = if (resultCode == RESULT_OK) data?.data else null
        if (request == null) {
            launchNextDownloadPicker()
            return
        }
        if (destination == null) {
            runCatching { request.body.close() }
            Toast.makeText(this, "Download cancelled.", Toast.LENGTH_SHORT).show()
            launchNextDownloadPicker()
            return
        }

        runCatching {
            contentResolver.takePersistableUriPermission(
                destination,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        copyDownloadToUri(request, destination)
        launchNextDownloadPicker()
    }

    private fun showFindInPage() {
        val tab = activeTab() ?: return
        val input = EditText(this).apply {
            setSingleLine(true)
            hint = "Find text on this page"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9298A8.toInt())
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Find in page")
            .setView(input)
            .setPositiveButton("Next", null)
            .setNeutralButton("Previous", null)
            .setNegativeButton("Close") { _, _ -> tab.session.clearFindMatches() }
            .create()
        dialog.setOnShowListener {
            fun search(forward: Boolean) {
                val query = input.text.toString().trim()
                if (query.isEmpty()) {
                    Toast.makeText(this, "Enter text to find.", Toast.LENGTH_SHORT).show()
                    return
                }
                tab.session.findInPage(query, forward) { result ->
                    runOnUiThread {
                        val message = if (!result.found) {
                            "No match found."
                        } else if (result.totalMatches > 0) {
                            "Match ${result.currentMatch} of ${result.totalMatches}"
                        } else {
                            "Match found."
                        }
                        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener { search(true) }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener { search(false) }
        }
        dialog.setOnCancelListener { tab.session.clearFindMatches() }
        dialog.show()
        dialog.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        )
    }

    private fun saveCurrentPageAsPdf() {
        val tab = activeTab()
        if (tab == null) {
            Toast.makeText(this, "No active page to export.", Toast.LENGTH_SHORT).show()
            return
        }
        tab.session.saveAsPdf { result ->
            runOnUiThread {
                result.fold(
                    onSuccess = { stream ->
                        awaitingPdfStream = stream
                        val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_TITLE, "webpage.pdf")
                        }
                        try {
                            startActivityForResult(picker, REQUEST_SAVE_PDF)
                        } catch (_: ActivityNotFoundException) {
                            awaitingPdfStream = null
                            runCatching { stream.close() }
                            Toast.makeText(this, "No file picker is available.", Toast.LENGTH_LONG).show()
                        }
                    },
                    onFailure = { error ->
                        Toast.makeText(
                            this,
                            "PDF export failed: ${error.localizedMessage ?: "Unable to create PDF."}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                )
            }
        }
    }

    private fun copyPdfToUri(stream: InputStream, destination: Uri) {
        downloadExecutor.execute {
            try {
                val output = contentResolver.openOutputStream(destination)
                    ?: throw IOException("Could not open the selected PDF destination.")
                stream.use { input ->
                    output.use { target ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            target.write(buffer, 0, count)
                        }
                        target.flush()
                    }
                }
                runOnUiThread {
                    Toast.makeText(this, "Webpage PDF saved.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                runCatching { stream.close() }
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "PDF save failed: ${error.localizedMessage ?: "Unable to save file."}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun showBackupExportDialog() {
        val password = EditText(this).apply {
            hint = "Backup passphrase (12+ characters)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val confirmation = EditText(this).apply {
            hint = "Confirm passphrase"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 8, 32, 0)
            addView(password, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(confirmation, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Export encrypted backup")
            .setMessage(
                "History, bookmarks and normal tab URLs will be encrypted. Private tabs, " +
                    "cookies, passwords and downloaded files are not included. Keep this passphrase safe."
            )
            .setView(fields)
            .setPositiveButton("Encrypt and save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val first = password.text.toString()
                val second = confirmation.text.toString()
                when {
                    first.length < 12 ->
                        Toast.makeText(this, "Use at least 12 characters.", Toast.LENGTH_SHORT).show()
                    first != second ->
                        Toast.makeText(this, "Passphrases do not match.", Toast.LENGTH_SHORT).show()
                    else -> {
                        persistOpenTabs()
                        val secret = first.toCharArray()
                        val payload = dataStore.createEncryptedBackupPayload(
                            searchRegistry.activeProviderId
                        )
                        dialog.dismiss()
                        downloadExecutor.execute {
                            val encrypted = runCatching {
                                EncryptedBrowserBackup.encrypt(payload, secret)
                            }
                            secret.fill(0.toChar())
                            payload.fill(0)
                            runOnUiThread {
                                encrypted.fold(
                                    onSuccess = { bytes ->
                                        awaitingBackupBytes = bytes
                                        val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                            addCategory(Intent.CATEGORY_OPENABLE)
                                            type = "application/octet-stream"
                                            putExtra(Intent.EXTRA_TITLE, "black-cat-browser-backup.bcat")
                                        }
                                        try {
                                            startActivityForResult(picker, REQUEST_EXPORT_BACKUP)
                                        } catch (_: ActivityNotFoundException) {
                                            awaitingBackupBytes = null
                                            bytes.fill(0)
                                            Toast.makeText(this, "No file picker is available.", Toast.LENGTH_LONG).show()
                                        }
                                    },
                                    onFailure = { error ->
                                        Toast.makeText(
                                            this,
                                            "Backup encryption failed: ${error.localizedMessage ?: "Unable to encrypt backup."}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showBackupImportDialog() {
        val password = EditText(this).apply {
            hint = "Backup passphrase"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Import encrypted backup")
            .setMessage(
                "Import replaces this browser's history, bookmarks and saved normal tabs. " +
                    "The current download list and saved files are not imported."
            )
            .setView(password)
            .setPositiveButton("Choose backup file", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pass = password.text.toString()
                if (pass.length < 12) {
                    Toast.makeText(this, "Enter the backup passphrase (12+ characters).", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                pendingImportPassphrase?.fill(0.toChar())
                pendingImportPassphrase = pass.toCharArray()
                dialog.dismiss()
                val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                try {
                    startActivityForResult(picker, REQUEST_IMPORT_BACKUP)
                } catch (_: ActivityNotFoundException) {
                    pendingImportPassphrase?.fill(0.toChar())
                    pendingImportPassphrase = null
                    Toast.makeText(this, "No file picker is available.", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    private fun copyBackupBytesToUri(bytes: ByteArray, destination: Uri) {
        downloadExecutor.execute {
            try {
                val output = contentResolver.openOutputStream(destination)
                    ?: throw IOException("Could not open the backup destination.")
                output.use { it.write(bytes); it.flush() }
                runOnUiThread {
                    Toast.makeText(this, "Encrypted backup saved.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Backup save failed: ${error.localizedMessage ?: "Unable to save file."}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                bytes.fill(0)
            }
        }
    }

    private fun importEncryptedBackup(uri: Uri, passphrase: CharArray) {
        downloadExecutor.execute {
            try {
                val input = contentResolver.openInputStream(uri)
                    ?: throw IOException("Could not open the selected backup.")
                val encrypted = input.use { source ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    try {
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            if (output.size() + count > MAX_BACKUP_FILE_BYTES) {
                                throw IOException("Backup file exceeds the 6 MB safety limit.")
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } finally {
                        buffer.fill(0)
                    }
                }
                val plain = try {
                    EncryptedBrowserBackup.decrypt(encrypted, passphrase)
                } finally {
                    // Ciphertext is no longer needed, including when authentication fails.
                    encrypted.fill(0)
                }
                val result = try {
                    runCatching { dataStore.importEncryptedBackupPayload(plain) }
                } finally {
                    // Clear decrypted history/bookmark/tab data from the temporary buffer.
                    plain.fill(0)
                }
                runOnUiThread {
                    result.fold(
                        onSuccess = { summary ->
                            if (searchRegistry.available().any { it.id == summary.searchProviderId }) {
                                searchRegistry.select(summary.searchProviderId)
                                settings.edit().putString("search_provider", summary.searchProviderId).apply()
                            }
                            tabs.forEach { it.session.stop(); it.session.destroy() }
                            tabs.clear()
                            activeIndex = -1
                            pageHost.removeAllViews()
                            if (dataStore.openTabs().isNotEmpty()) restoreOpenTabs() else {
                                settings.edit().putString("last_url", homeUrl).apply()
                                openTab(homeUrl)
                            }
                            Toast.makeText(
                                this,
                                "Backup imported: ${summary.bookmarkCount} bookmarks, " +
                                    "${summary.historyCount} history entries, ${summary.tabCount} tabs.",
                                Toast.LENGTH_LONG
                            ).show()
                        },
                        onFailure = { error ->
                            Toast.makeText(
                                this,
                                "Backup import failed: ${error.localizedMessage ?: "Invalid backup."}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    )
                }
            } catch (error: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Backup could not be opened: ${error.localizedMessage ?: "Wrong passphrase or damaged file."}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                passphrase.fill(0.toChar())
            }
        }
    }

    private fun printCurrentPage() {
        val tab = activeTab() ?: return
        tab.session.printPage { started ->
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (started) "Android print dialog opened." else "Could not start printing.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun copyDownloadToUri(request: BrowserDownloadRequest, destination: Uri) {
        downloadExecutor.execute {
            try {
                val output = contentResolver.openOutputStream(destination)
                    ?: throw IOException("Could not open the selected destination.")
                var copied = 0L
                request.body.use { input ->
                    output.use { target ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            target.write(buffer, 0, count)
                            copied += count
                        }
                        target.flush()
                    }
                }
                if (!request.privateMode) dataStore.addDownload(
                    DownloadRecord(
                        sourceUrl = request.sourceUrl,
                        fileName = request.suggestedFileName,
                        mimeType = request.mimeType,
                        contentUri = destination.toString(),
                        completedAt = System.currentTimeMillis(),
                        sizeBytes = copied
                    )
                )
                runOnUiThread {
                    Toast.makeText(
                        this,
                        if (request.privateMode) {
                            "Saved ${request.suggestedFileName}. Private download not added to history."
                        } else {
                            "Saved ${request.suggestedFileName} (${formatBytes(copied)})."
                        },
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (error: Exception) {
                runCatching { request.body.close() }
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Download failed: ${error.localizedMessage ?: "Unable to save file."}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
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

    private fun confirmClearAllBrowsingData() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Clear all browsing data?")
            .setMessage(
                "This closes all open tabs and clears browser history, bookmarks, downloads list, " +
                    "cookies, cache and saved website permissions. Files already saved to your device are not deleted."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear data") { _, _ -> clearAllBrowsingData() }
            .show()
    }

    private fun clearAllBrowsingData() {
        tabs.forEach { it.session.stop(); it.session.destroy() }
        tabs.clear()
        activeIndex = -1
        pageHost.removeAllViews()

        val privacyController = engineRegistry.available()
            .firstOrNull { it.id == "gecko" } as? BrowserPrivacyController
        if (privacyController == null) {
            openTab(homeUrl)
            Toast.makeText(this, "This engine does not support full data clearing.", Toast.LENGTH_LONG).show()
            return
        }

        privacyController.clearAllWebsiteData(applicationContext) { success ->
            runOnUiThread {
                if (success) {
                    dataStore.clearAllBrowserMetadata()
                    Toast.makeText(this, "Browsing data cleared.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Website data could not be fully cleared.", Toast.LENGTH_LONG).show()
                }
                openTab(homeUrl)
            }
        }
    }

    private fun handleBrowserBackPressed() {
        val tab = activeTab()
        if (tab == null) {
            finish()
            return
        }
        tab.session.handleBackPressed { handled ->
            runOnUiThread {
                if (!handled && !isFinishing && !isDestroyed) {
                    when {
                        tab.session.canGoBack -> tab.session.goBack()
                        tabs.size > 1 -> closeCurrentTab()
                        else -> finish()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        activeTab()?.session?.setActive(true)
    }

    override fun onStop() {
        persistOpenTabs()
        tabs.forEach { it.session.setActive(false) }
        super.onStop()
    }

    override fun onDestroy() {
        persistOpenTabs()
        tabs.forEach { it.session.stop(); it.session.destroy() }
        tabs.clear()
        downloadQueue.forEach { runCatching { it.body.close() } }
        downloadQueue.clear()
        awaitingSaveLocation?.let { runCatching { it.body.close() } }
        awaitingSaveLocation = null
        awaitingPdfStream?.let { runCatching { it.close() } }
        awaitingPdfStream = null
        awaitingBackupBytes?.fill(0)
        awaitingBackupBytes = null
        pendingImportPassphrase?.fill(0.toChar())
        pendingImportPassphrase = null
        downloadExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_SAVE_DOWNLOAD = 7413
        private const val REQUEST_SAVE_PDF = 7414
        private const val REQUEST_EXPORT_BACKUP = 7415
        private const val REQUEST_IMPORT_BACKUP = 7416
        private const val TAG = "BlackCatBrowser"
        private const val MAX_QUEUED_DOWNLOADS = 5
        private const val MAX_OPEN_TABS = 20
        private const val MAX_BACKUP_FILE_BYTES = 6 * 1024 * 1024
    }
}
