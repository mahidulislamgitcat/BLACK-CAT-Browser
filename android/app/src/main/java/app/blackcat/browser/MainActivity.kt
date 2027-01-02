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
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import android.widget.TextView
import app.blackcat.browser.core.BrowserTab
import app.blackcat.browser.core.OmniboxResolver
import app.blackcat.browser.core.OmniboxResult
import app.blackcat.browser.core.LatestRequestGate
import app.blackcat.browser.core.TabOverviewText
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
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
    private val homeUrl = "about:blank"
    private val downloadQueue = ArrayDeque<BrowserDownloadRequest>()
    private var awaitingSaveLocation: BrowserDownloadRequest? = null
    private var awaitingPdfStream: InputStream? = null
    private var awaitingBackupBytes: ByteArray? = null
    private var pendingImportPassphrase: CharArray? = null
    private lateinit var browserRoot: LinearLayout
    private lateinit var navigationBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var tabBarContainer: android.widget.HorizontalScrollView
    private lateinit var toolbarShortcutButton: Button
    private var customizeScreenVisible = false
    private var customizeReturnToSettings = false
    private lateinit var homePanel: ScrollView
    private lateinit var suggestionPanel: LinearLayout
    private var settingsScreenVisible = false
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private val suggestionExecutor = Executors.newSingleThreadExecutor()
    private val suggestionHandler = Handler(Looper.getMainLooper())
    private var pendingSuggestionTask: Runnable? = null
    private val suggestionRequestGate = LatestRequestGate()
    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var lastShakeAt = 0L
    private var lastAccelerometerAt = 0L
    private var lastAccelX = 0f
    private var lastAccelY = 0f
    private var lastAccelZ = 0f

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
                TemplateSearchProvider("bing", "Bing", "https://www.bing.com/search?q={query}"),
                TemplateSearchProvider("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q={query}"),
                TemplateSearchProvider("yahoo", "Yahoo", "https://search.yahoo.com/search?p={query}"),
                TemplateSearchProvider("ecosia", "Ecosia", "https://www.ecosia.org/search?q={query}"),
                TemplateSearchProvider("brave", "Brave Search", "https://search.brave.com/search?q={query}"),
                TemplateSearchProvider("startpage", "Startpage", "https://www.startpage.com/sp/search?query={query}"),
                TemplateSearchProvider("qwant", "Qwant", "https://www.qwant.com/?q={query}"),
                TemplateSearchProvider("mojeek", "Mojeek", "https://www.mojeek.com/search?q={query}"),
                TemplateSearchProvider("yandex", "Yandex", "https://yandex.com/search/?text={query}")
            ),
            defaultProviderId = settings.getString("search_provider", "google") ?: "google"
        )
        buildBrowserUi()
        if (settings.getBoolean("onboarding_complete", false)) {
            restoreOpenTabs()
            if (settings.getBoolean("reopen_customize_after_recreate", false)) {
                val returnToSettings = settings.getBoolean("customize_return_to_settings", false)
                settings.edit()
                    .remove("reopen_customize_after_recreate")
                    .remove("customize_return_to_settings")
                    .apply()
                showCustomizeSettings(returnToSettings)
            }
        } else {
            showOnboarding()
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun homepageWallpaperColor(): Int =
        when (settings.getString("homepage_wallpaper", "midnight")) {
            "violet" -> if (isLightAppearance()) 0xFFF0E7FA.toInt() else 0xFF291D38.toInt()
            "ocean" -> if (isLightAppearance()) 0xFFE1F1F5.toInt() else 0xFF172D39.toInt()
            else -> pageBackgroundColor()
        }

    private fun isLightAppearance(): Boolean = when (settings.getString("theme_mode", "dark")) {
        "light" -> true
        "system" -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES
        else -> false
    }

    private fun pageBackgroundColor(): Int =
        if (isLightAppearance()) 0xFFF0F8FA.toInt() else 0xFF202535.toInt()

    private fun surfaceColor(): Int =
        if (isLightAppearance()) 0xFFFFFFFF.toInt() else 0xFF292D3D.toInt()

    private fun raisedSurfaceColor(): Int =
        if (isLightAppearance()) 0xFFE4F1F4.toInt() else 0xFF34394B.toInt()

    private fun primaryTextColor(): Int =
        if (isLightAppearance()) 0xFF17212B.toInt() else 0xFFF7F8FC.toInt()

    private fun secondaryTextColor(): Int =
        if (isLightAppearance()) 0xFF667783.toInt() else 0xFFADB6C7.toInt()

    private fun accentColor(): Int = when (settings.getString("theme_accent", "aqua")) {
        "sky" -> 0xFF43B9F0.toInt()
        "twilight" -> 0xFFB47BE8.toInt()
        "sunset" -> 0xFFF05A9A.toInt()
        "lava" -> 0xFFFF795C.toInt()
        "obsidian" -> 0xFFD7DCE8.toInt()
        else -> 0xFF65B6C2.toInt()
    }

    private fun roundedBackground(color: Int, radiusDp: Int = 18): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun buildBrowserUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pageBackgroundColor())
        }
        browserRoot = root

        // Keep browser controls clear of Android's status bar, display cutouts and gesture area.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        fun chromeButton(label: String, action: () -> Unit): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                minWidth = dp(42)
                minHeight = dp(42)
                setPadding(dp(5), 0, dp(5), 0)
                setTextColor(primaryTextColor())
                background = roundedBackground(raisedSurfaceColor(), 14)
                stateListAnimator = null
                setOnClickListener { action() }
            }

        navigationBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(pageBackgroundColor())
        }

        addressBar = EditText(this).apply {
            contentDescription = "Address and search bar"
            setSingleLine(true)
            textSize = 14f
            hint = "Search or enter website"
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            background = roundedBackground(surfaceColor(), 17)
            setPadding(dp(14), 0, dp(12), 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEARCH) {
                    navigate(addressBar.text.toString())
                    true
                } else false
            }
        }
        addressBar.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                scheduleAddressSuggestions(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        addressBar.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) suggestionHandler.postDelayed({ hideAddressSuggestions() }, 160)
            else if (addressBar.text.isNotBlank()) scheduleAddressSuggestions(addressBar.text.toString())
        }
        navigationBar.addView(addressBar, LinearLayout.LayoutParams(0, dp(48), 1f))
        forwardButton = chromeButton("›") { activeTab()?.session?.goForward() }.apply {
            contentDescription = "Go forward"
        }
        navigationBar.addView(
            forwardButton,
            LinearLayout.LayoutParams(dp(38), dp(46)).apply { marginStart = dp(5) }
        )
        navigationBar.addView(
            chromeButton("↻") { activeTab()?.session?.reload() }.apply {
                contentDescription = "Reload page"
            },
            LinearLayout.LayoutParams(dp(44), dp(46)).apply { marginStart = dp(7) }
        )
        toolbarShortcutButton = chromeButton("+") { performToolbarShortcut() }.apply {
            contentDescription = "Open a new tab"
        }
        navigationBar.addView(
            toolbarShortcutButton,
            LinearLayout.LayoutParams(dp(44), dp(46)).apply { marginStart = dp(5) }
        )
        installAddressBarGestures()
        root.addView(navigationBar)

        suggestionPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(8))
            setBackgroundColor(surfaceColor())
            visibility = View.GONE
        }
        root.addView(suggestionPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        tabBarContainer = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            setBackgroundColor(pageBackgroundColor())
            addView(tabBar, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(tabBarContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        statusButton = chromeButton("BLACK CAT • GeckoView") { showEngineSettings() }.apply {
            isClickable = false
            gravity = Gravity.CENTER
            textSize = 10f
            setTextColor(secondaryTextColor())
            background = roundedBackground(pageBackgroundColor(), 0)
        }
        root.addView(statusButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(24)
        ))

        pageHost = FrameLayout(this).apply {
            setBackgroundColor(pageBackgroundColor())
        }
        root.addView(pageHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        homePanel = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(homepageWallpaperColor())
            visibility = View.GONE
        }
        buildHomePanel()
        pageHost.addView(homePanel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(7), dp(7), dp(7))
            setBackgroundColor(surfaceColor())
        }

        fun bottomAction(icon: String, caption: String, action: () -> Unit): Button =
            Button(this).apply {
                text = icon + "\n" + caption
                isAllCaps = false
                textSize = 10f
                minWidth = 0
                minHeight = dp(54)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                gravity = Gravity.CENTER
                setTextColor(primaryTextColor())
                background = roundedBackground(surfaceColor(), 13)
                stateListAnimator = null
                setOnClickListener { action() }
            }

        backButton = bottomAction("‹", "Back") {
            activeTab()?.session?.goBack()
        }.apply { contentDescription = "Go back" }
        tabsButton = bottomAction("▢", "Tabs") { showTabs() }.apply {
            contentDescription = "Show open tabs"
        }

        bottomBar.addView(backButton, LinearLayout.LayoutParams(0, dp(56), 1f))
        bottomBar.addView(
            bottomAction("⌂", "Home") { navigateHome() },
            LinearLayout.LayoutParams(0, dp(56), 1f)
        )
        bottomBar.addView(
            bottomAction("☰", "Menu") { showBrowserMenu() },
            LinearLayout.LayoutParams(0, dp(56), 1f)
        )
        bottomBar.addView(
            bottomAction("↓", "Files") { showDownloads() },
            LinearLayout.LayoutParams(0, dp(56), 1f)
        )
        bottomBar.addView(tabsButton, LinearLayout.LayoutParams(0, dp(56), 1f))
        root.addView(bottomBar)
        applyBrowserChromeLayout()
        setContentView(root)
        window.statusBarColor = pageBackgroundColor()
        window.navigationBarColor = surfaceColor()
    }

    private fun buildHomePanel() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(24))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        brand.addView(TextView(this).apply {
            text = "BLACK CAT"
            textSize = 28f
            setTextColor(primaryTextColor())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        brand.addView(TextView(this).apply {
            text = "PRIVATE • FAST • PERSONAL"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(accentColor())
        })
        header.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val settingsShortcut = TextView(this).apply {
            text = "⚙"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(primaryTextColor())
            background = roundedBackground(surfaceColor(), 15)
            setOnClickListener { showAppSettings() }
            contentDescription = "Settings"
        }
        header.addView(settingsShortcut, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.addView(header)

        content.addView(TextView(this).apply {
            text = "Your browser. Your rules."
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(primaryTextColor())
            setPadding(0, dp(25), 0, dp(5))
        })
        content.addView(TextView(this).apply {
            text = "Search the web with privacy controls built in."
            textSize = 14f
            setTextColor(secondaryTextColor())
            setPadding(0, 0, 0, dp(18))
        })

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(7), dp(6))
            background = roundedBackground(surfaceColor(), 18)
        }
        searchRow.addView(TextView(this).apply {
            text = "⌕"
            textSize = 25f
            setTextColor(accentColor())
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(34), dp(44)))
        val searchInput = EditText(this).apply {
            hint = "Search in " + searchRegistry.active().displayName
            textSize = 14f
            setSingleLine(true)
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(5), 0, dp(5), 0)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                    actionId == EditorInfo.IME_ACTION_GO) {
                    navigate(text.toString())
                    true
                } else false
            }
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        val searchAction = TextView(this).apply {
            text = "GO"
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFF17212B.toInt())
            gravity = Gravity.CENTER
            background = roundedBackground(accentColor(), 13)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { navigate(searchInput.text.toString()) }
        }
        searchRow.addView(searchAction, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)
        ))
        content.addView(searchRow)

        fun addHomeLinkSection(title: String, entries: List<String>) {
            val visibleEntries = entries.asReversed().take(4)
            if (visibleEntries.isEmpty()) return
            content.addView(TextView(this).apply {
                text = title
                textSize = 11f
                letterSpacing = 0.12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(secondaryTextColor())
                setPadding(dp(2), dp(22), 0, dp(8))
            })
            visibleEntries.forEach { entry ->
                val link = TextView(this).apply {
                    text = entry
                    textSize = 14f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(primaryTextColor())
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(15), dp(13), dp(15), dp(13))
                    background = roundedBackground(surfaceColor(), 14)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { navigate(entry) }
                }
                content.addView(link, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7) })
            }
        }

        if (settings.getBoolean("homepage_continue_enabled", false)) {
            val lastUrl = settings.getString("last_url", "").orEmpty()
            if (lastUrl.isNotBlank() && !lastUrl.equals(homeUrl, ignoreCase = true)) {
                addHomeLinkSection("CONTINUE", listOf(lastUrl))
            }
        }
        if (settings.getBoolean("homepage_bookmarks_enabled", false)) {
            addHomeLinkSection("BOOKMARKS", dataStore.bookmarks())
        }
        if (settings.getBoolean("homepage_recently_visited_enabled", false)) {
            addHomeLinkSection("RECENTLY VISITED", dataStore.history())
        }

        if (settings.getBoolean("homepage_shortcuts_enabled", true)) {
            content.addView(TextView(this).apply {
            text = "QUICK ACCESS"
            textSize = 11f
            letterSpacing = 0.14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(secondaryTextColor())
            setPadding(dp(2), dp(25), 0, dp(10))
        })

        fun shortcut(icon: String, title: String, detail: String, action: () -> Unit): LinearLayout {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(9), dp(10), dp(9))
                background = roundedBackground(surfaceColor(), 17)
                setOnClickListener { action() }
            }
            card.addView(TextView(this).apply {
                text = icon
                textSize = 21f
                setTextColor(accentColor())
            })
            card.addView(TextView(this).apply {
                text = title
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(primaryTextColor())
            })
            card.addView(TextView(this).apply {
                text = detail
                textSize = 10f
                setTextColor(secondaryTextColor())
            })
            return card
        }

        val rowOne = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rowOne.addView(shortcut("G", "Google", "Web search") {
            navigate("https://www.google.com/")
        }, LinearLayout.LayoutParams(0, dp(106), 1f).apply { marginEnd = dp(8) })
        rowOne.addView(shortcut("★", "Bookmarks", "Saved websites") {
            showSavedItems(dataStore.bookmarks(), "Bookmarks")
        }, LinearLayout.LayoutParams(0, dp(106), 1f).apply { marginStart = dp(8) })
        content.addView(rowOne)

        val rowTwo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        rowTwo.addView(shortcut("↓", "Downloads", "Your saved files") {
            showDownloads()
        }, LinearLayout.LayoutParams(0, dp(106), 1f).apply { marginEnd = dp(8) })
        rowTwo.addView(shortcut("◷", "History", "Recently visited") {
            showSavedItems(dataStore.history(), "History")
        }, LinearLayout.LayoutParams(0, dp(106), 1f).apply { marginStart = dp(8) })
        content.addView(rowTwo)
        }

        val privacyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(17), dp(18), dp(17))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(accentColor(), 0xFF47558C.toInt())
            ).apply { cornerRadius = dp(20).toFloat() }
        }
        privacyCard.addView(TextView(this).apply {
            text = "YOUR PRIVACY MATTERS"
            textSize = 10f
            letterSpacing = 0.12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
        })
        privacyCard.addView(TextView(this).apply {
            text = "Tracking protection is on"
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, dp(7), 0, dp(3))
        })
        privacyCard.addView(TextView(this).apply {
            text = "Open a private tab when you want a separate, non-persistent browsing session."
            textSize = 12f
            setTextColor(0xFFF1F4FA.toInt())
        })
        val privateButton = TextView(this).apply {
            text = "＋  New private tab"
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFF17212B.toInt())
            gravity = Gravity.CENTER
            background = roundedBackground(0xFFFFFFFF.toInt(), 13)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            setOnClickListener { openTab(homeUrl, privateMode = true) }
        }
        privacyCard.addView(privateButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })
        if (settings.getBoolean("homepage_privacy_report_enabled", true)) {
            content.addView(privacyCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(22) })
        }

        content.addView(TextView(this).apply {
            text = "BLACK CAT Browser  •  GeckoView"
            textSize = 10f
            setTextColor(secondaryTextColor())
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
        })
        homePanel.removeAllViews()
        homePanel.addView(content, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun updateHomeVisibility() {
        if (!::homePanel.isInitialized || !::navigationBar.isInitialized) return
        val tab = activeTab()
        val isHome = tab == null || tab.url.isBlank() || tab.url.equals("about:blank", ignoreCase = true)
        homePanel.visibility = if (isHome) View.VISIBLE else View.GONE
        navigationBar.visibility = if (isHome) View.GONE else View.VISIBLE
        refreshTabStrip()
        statusButton.visibility = if (isHome) View.GONE else View.VISIBLE
        if (tab != null) {
            tab.session.view.visibility = if (isHome) View.GONE else View.VISIBLE
        }
        if (isHome) homePanel.bringToFront()
    }

    private fun ensureHomePanelAttached() {
        if (::homePanel.isInitialized && ::pageHost.isInitialized && homePanel.parent == null) {
            pageHost.addView(homePanel, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
    }

    private fun navigateHome() {
        val tab = activeTab()
        if (tab == null) {
            openTab(homeUrl)
            return
        }
        runCatching { tab.session.stop() }
        tab.url = homeUrl
        tab.title = "New tab"
        runCatching { tab.session.loadUrl(homeUrl) }
        updateHomeVisibility()
        persistOpenTabs()
    }

    private fun showOnboarding() {
        var step = 0
        var selectedAccent = settings.getString("theme_accent", "aqua") ?: "aqua"
        var selectedMode = settings.getString("theme_mode", "dark") ?: "dark"

        val onboardingRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(24))
            setBackgroundColor(pageBackgroundColor())
        }

        fun finishSetup() {
            settings.edit()
                .putString("theme_accent", selectedAccent)
                .putString("theme_mode", selectedMode)
                .putBoolean("onboarding_complete", true)
                .apply()
            setContentView(browserRoot)
            window.statusBarColor = pageBackgroundColor()
            window.navigationBarColor = surfaceColor()
            restoreOpenTabs()
        }

        lateinit var renderStep: () -> Unit
        renderStep = {
            onboardingRoot.removeAllViews()
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(this).apply {
                text = "BLACK CAT  /  SETUP"
                textSize = 11f
                letterSpacing = 0.1f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(accentColor())
            }, LinearLayout.LayoutParams(0, dp(40), 1f))
            val skip = TextView(this).apply {
                text = "Skip"
                textSize = 13f
                setTextColor(secondaryTextColor())
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(4), dp(8))
                setOnClickListener { finishSetup() }
            }
            topRow.addView(skip)
            onboardingRoot.addView(topRow)

            val progress = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(25))
            }
            repeat(3) { index ->
                val line = View(this).apply {
                    background = roundedBackground(
                        if (index <= step) accentColor() else raisedSurfaceColor(), 4
                    )
                }
                progress.addView(line, LinearLayout.LayoutParams(0, dp(4), 1f).apply {
                    marginEnd = if (index == 2) 0 else dp(7)
                })
            }
            onboardingRoot.addView(progress)

            val scroller = ScrollView(this).apply { isFillViewport = true }
            val page = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }

            when (step) {
                0 -> {
                    page.addView(TextView(this).apply {
                        text = "Welcome to"
                        textSize = 19f
                        setTextColor(secondaryTextColor())
                    })
                    page.addView(TextView(this).apply {
                        text = "BLACK CAT"
                        textSize = 36f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(primaryTextColor())
                        setPadding(0, dp(3), 0, dp(19))
                    })
                    val hero = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(20), dp(24), dp(20), dp(24))
                        background = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(accentColor(), 0xFF47558C.toInt())
                        ).apply { cornerRadius = dp(22).toFloat() }
                    }
                    hero.addView(TextView(this).apply {
                        text = "Your private browser is here."
                        textSize = 25f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(0xFFFFFFFF.toInt())
                    })
                    hero.addView(TextView(this).apply {
                        text = "Browse with more control, fewer distractions and a look that feels like yours."
                        textSize = 15f
                        setTextColor(0xFFF2F5FB.toInt())
                        setPadding(0, dp(12), 0, 0)
                    })
                    page.addView(hero)
                    page.addView(TextView(this).apply {
                        text = "A fresh start page, private tabs, saved sites and downloads — all in one browser."
                        textSize = 15f
                        setTextColor(secondaryTextColor())
                        setPadding(0, dp(24), 0, 0)
                    })
                }
                1 -> {
                    page.addView(TextView(this).apply {
                        text = "Browse with confidence"
                        textSize = 27f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(primaryTextColor())
                    })
                    page.addView(TextView(this).apply {
                        text = "These privacy controls are already part of BLACK CAT."
                        textSize = 14f
                        setTextColor(secondaryTextColor())
                        setPadding(0, dp(7), 0, dp(18))
                    })
                    val features = listOf(
                        "◉" to ("Private tabs" to "Private sessions are kept out of normal history and saved tab backups."),
                        "⬡" to ("Tracking protection" to "GeckoView tracking protection is enabled for browser sessions."),
                        "⌁" to ("Permission safety" to "Camera and microphone permission requests are denied by the browser engine."),
                        "⌫" to ("Clear browsing data" to "Clear browser history and website data from the browser menu.")
                    )
                    features.forEach { (icon, details) ->
                        val card = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(15), dp(14), dp(15), dp(14))
                            background = roundedBackground(surfaceColor(), 17)
                        }
                        card.addView(TextView(this).apply {
                            text = icon
                            textSize = 23f
                            setTextColor(accentColor())
                            gravity = Gravity.CENTER
                        }, LinearLayout.LayoutParams(dp(42), dp(48)))
                        val textColumn = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(10), 0, 0, 0)
                        }
                        textColumn.addView(TextView(this).apply {
                            text = details.first
                            textSize = 15f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(primaryTextColor())
                        })
                        textColumn.addView(TextView(this).apply {
                            text = details.second
                            textSize = 12f
                            setTextColor(secondaryTextColor())
                            setPadding(0, dp(3), 0, 0)
                        })
                        card.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        page.addView(card, LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(10) })
                    }
                }
                else -> {
                    page.addView(TextView(this).apply {
                        text = "Set your vibe"
                        textSize = 29f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(primaryTextColor())
                    })
                    page.addView(TextView(this).apply {
                        text = "Pick a theme that matches your mood."
                        textSize = 14f
                        setTextColor(secondaryTextColor())
                        setPadding(0, dp(7), 0, dp(20))
                    })
                    val modes = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    listOf("dark", "light").forEach { mode ->
                        val pill = TextView(this).apply {
                            text = if (mode == "dark") "Dark" else "Light"
                            textSize = 14f
                            gravity = Gravity.CENTER
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(if (selectedMode == mode) 0xFF17212B.toInt() else primaryTextColor())
                            background = roundedBackground(
                                if (selectedMode == mode) accentColor() else surfaceColor(), 18
                            )
                            setOnClickListener {
                                selectedMode = mode
                                renderStep()
                            }
                        }
                        modes.addView(pill, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                            marginEnd = dp(8)
                        })
                    }
                    page.addView(modes)

                    val colors = listOf(
                        "aqua" to ("Aqua" to 0xFF65B6C2.toInt()),
                        "sky" to ("Sky" to 0xFF43B9F0.toInt()),
                        "twilight" to ("Twilight" to 0xFFB47BE8.toInt()),
                        "sunset" to ("Sunset" to 0xFFF05A9A.toInt()),
                        "lava" to ("Lava" to 0xFFFF795C.toInt()),
                        "obsidian" to ("Obsidian" to 0xFFD7DCE8.toInt())
                    )
                    colors.chunked(2).forEach { pair ->
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, dp(11), 0, 0)
                        }
                        pair.forEach { (id, choice) ->
                            val swatch = TextView(this).apply {
                                text = "●   " + choice.first +
                                    if (selectedAccent == id) "   ✓" else ""
                                textSize = 14f
                                setTypeface(typeface, android.graphics.Typeface.BOLD)
                                setTextColor(if (isLightAppearance()) 0xFF17212B.toInt() else 0xFFF7F8FC.toInt())
                                background = roundedBackground(
                                    if (selectedAccent == id) choice.second else surfaceColor(), 15
                                )
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(13), 0, dp(8), 0)
                                setOnClickListener {
                                    selectedAccent = id
                                    renderStep()
                                }
                            }
                            row.addView(swatch, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                                if (row.childCount == 0) marginEnd = dp(8) else marginStart = dp(8)
                            })
                        }
                        page.addView(row)
                    }
                }
            }

            scroller.addView(page)
            onboardingRoot.addView(scroller, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ))

            val continueButton = Button(this).apply {
                text = if (step == 2) "Start browsing" else "Continue"
                isAllCaps = false
                textSize = 16f
                setTextColor(0xFF17212B.toInt())
                background = roundedBackground(accentColor(), 18)
                setOnClickListener {
                    if (step < 2) {
                        step += 1
                        renderStep()
                    } else {
                        finishSetup()
                    }
                }
            }
            onboardingRoot.addView(continueButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)
            ).apply { topMargin = dp(12) })
        }

        renderStep()
        setContentView(onboardingRoot)
    }

    private fun showAppSettings() {
        showSettingsScreen()
    }

    private fun closeSettingsScreen() {
        if (!settingsScreenVisible) return
        if (customizeScreenVisible) {
            customizeScreenVisible = false
            if (customizeReturnToSettings) {
                customizeReturnToSettings = false
                showSettingsScreen()
                return
            }
        }
        customizeReturnToSettings = false
        settingsScreenVisible = false
        setContentView(browserRoot)
        window.statusBarColor = pageBackgroundColor()
        window.navigationBarColor = surfaceColor()
        activeTab()?.session?.setActive(true)
    }

    private fun showSettingsScreen() {
        customizeScreenVisible = false
        customizeReturnToSettings = false
        settingsScreenVisible = true
        val light = isLightAppearance()
        val backgroundColor = if (light) 0xFFF5F4F6.toInt() else 0xFF1F1D20.toInt()
        val cardColor = if (light) 0xFFFFFFFF.toInt() else 0xFF302E32.toInt()
        val dividerColor = if (light) 0xFFE4E1E5.toInt() else 0xFF403D42.toInt()
        val textColor = primaryTextColor()
        val secondary = secondaryTextColor()
        val settingRows = mutableListOf<View>()
        var currentSection = "General"

        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundColor(backgroundColor)
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            contentDescription = "Back"
            setOnClickListener { closeSettingsScreen() }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(52), dp(60)))

        val title = TextView(this).apply {
            text = "Settings"
            textSize = 25f
            setTextColor(textColor)
            setPadding(dp(8), 0, 0, 0)
        }
        toolbar.addView(title, LinearLayout.LayoutParams(0, dp(60), 1f))

        val searchField = EditText(this).apply {
            hint = "Search settings"
            textSize = 16f
            isSingleLine = true
            setTextColor(textColor)
            setHintTextColor(secondary)
            background = null
            visibility = View.GONE
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val searchButton = TextView(this).apply {
            text = "⌕"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            contentDescription = "Search settings"
        }
        toolbar.addView(searchField, LinearLayout.LayoutParams(0, dp(54), 1f))
        toolbar.addView(searchButton, LinearLayout.LayoutParams(dp(48), dp(60)))
        searchButton.setOnClickListener {
            if (searchField.visibility == View.GONE) {
                title.visibility = View.GONE
                searchField.visibility = View.VISIBLE
                searchField.requestFocus()
                val input = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager
                input.showSoftInput(searchField, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } else {
                searchField.text.clear()
                searchField.visibility = View.GONE
                title.visibility = View.VISIBLE
            }
        }
        searchField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim()?.lowercase().orEmpty()
                settingRows.forEach { item ->
                    val searchable = (item.tag as? String).orEmpty().lowercase()
                    item.visibility = if (query.isBlank() || searchable.contains(query)) View.VISIBLE else View.GONE
                }
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        screen.addView(toolbar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(60)
        ))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        scroll.addView(content, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        screen.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val profileCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(15), dp(18), dp(15))
            background = roundedBackground(cardColor, 18)
        }
        profileCard.addView(TextView(this).apply {
            text = "◈"
            textSize = 29f
            gravity = Gravity.CENTER
            setTextColor(accentColor())
        }, LinearLayout.LayoutParams(dp(52), dp(52)))
        val profileText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        profileText.addView(TextView(this).apply {
            text = "BLACK CAT Browser"
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(textColor)
        })
        profileText.addView(TextView(this).apply {
            text = "Your browser preferences and privacy controls"
            textSize = 12f
            setTextColor(secondary)
            setPadding(0, dp(3), 0, 0)
        })
        profileCard.addView(profileText, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        content.addView(profileCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        fun section(label: String) {
            currentSection = label
            content.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(textColor)
                setPadding(dp(16), dp(22), dp(8), dp(12))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        fun row(
            label: String,
            summary: String = "",
            trailing: String = "›",
            enabled: Boolean = true,
            action: (() -> Unit)? = null
        ) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(14), dp(12))
                minimumHeight = if (summary.isBlank()) dp(62) else dp(74)
                alpha = if (enabled) 1f else 0.68f
                tag = "${currentSection} ${label} ${summary} ${trailing}"
                isClickable = enabled && action != null
                isFocusable = enabled && action != null
            }
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            labels.addView(TextView(this).apply {
                text = label
                textSize = 16f
                setTextColor(textColor)
            })
            if (summary.isNotBlank()) {
                labels.addView(TextView(this).apply {
                    text = summary
                    textSize = 14f
                    setTextColor(secondary)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (trailing.isNotBlank()) {
                item.addView(TextView(this).apply {
                    text = trailing
                    textSize = if (trailing == "COMING SOON") 9f else 21f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(if (trailing == "COMING SOON") secondary else textColor)
                    if (trailing == "COMING SOON") {
                        background = roundedBackground(dividerColor, 20)
                        setPadding(dp(9), dp(6), dp(9), dp(6))
                    }
                })
            }
            if (enabled && action != null) item.setOnClickListener { action.invoke() }
            content.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            content.addView(View(this).apply { setBackgroundColor(dividerColor) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(16)
                })
            settingRows.add(item)
        }

        fun runInBrowser(action: () -> Unit) {
            closeSettingsScreen()
            action()
        }

        section("General")
        row("Search", searchRegistry.active().displayName) {
            runInBrowser { showSearchSettings() }
        }
        row("Tabs", "Layout, tab groups and automatic closing") {
            runInBrowser { showTabSettings() }
        }
        row("Homepage", "Customize shortcuts, sections and opening screen") {
            showHomepageSettings(returnToSettings = true)
        }
        row("Customize", "Theme, toolbar, shortcuts and gestures") {
            showCustomizeSettings(returnToSettings = true)
        }
        row("Passwords", "Password manager is not available yet", "COMING SOON", false)
        row("Autofill", "Autofill controls are not available yet", "COMING SOON", false)
        row("Accessibility", "Use Android accessibility settings") {
            runInBrowser {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { Toast.makeText(this, "Accessibility settings could not be opened.", Toast.LENGTH_SHORT).show() }
            }
        }
        row("Language", "English") {
            Toast.makeText(this, "English is the only interface language currently available.", Toast.LENGTH_LONG).show()
        }
        row("Translations", "Translation controls are not available yet", "COMING SOON", false)
        row("Page summaries", "AI page summaries are not available yet", "COMING SOON", false)
        row("AI controls", "No AI features are enabled", "COMING SOON", false)
        row("Set as default browser", "Choose BLACK CAT in Android default apps") {
            runInBrowser {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val roleManager = getSystemService(android.app.role.RoleManager::class.java)
                        if (roleManager != null && roleManager.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER)) {
                            startActivityForResult(
                                roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER),
                                REQUEST_DEFAULT_BROWSER
                            )
                        } else {
                            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                        }
                    } else {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                    }
                } catch (_: Exception) {
                    Toast.makeText(this, "Default browser settings could not be opened.", Toast.LENGTH_LONG).show()
                }
            }
        }

        section("Privacy and security")
        row("Private browsing", "Open a non-persistent private tab") {
            runInBrowser { openTab(homeUrl, privateMode = true) }
        }
        row("Built-in VPN", "VPN service is not available yet", "COMING SOON", false)
        row("HTTPS-Only Mode", "HTTPS-only enforcement is not configurable yet", "COMING SOON", false)
        row("DNS over HTTPS", "Custom DNS-over-HTTPS is not available yet", "COMING SOON", false)
        row("Enhanced Tracking Protection", "GeckoView tracking protection is enabled") {
            android.app.AlertDialog.Builder(this)
                .setTitle("Enhanced Tracking Protection")
                .setMessage("Tracking protection is enabled for GeckoView browsing sessions.")
                .setPositiveButton("OK", null)
                .show()
        }
        row("Site settings", "Website permissions are denied by default") {
            android.app.AlertDialog.Builder(this)
                .setTitle("Site settings")
                .setMessage("Camera, microphone and location requests are denied by default. Per-site permission controls are not available yet.")
                .setPositiveButton("OK", null)
                .show()
        }
        row("Delete browsing data", "Clear history, bookmarks, downloads list and website data") {
            runInBrowser { confirmClearAllBrowsingData() }
        }
        row("Delete browsing data on quit", "Automatic clearing on exit is not available yet", "COMING SOON", false)
        row("Notifications", "Manage BLACK CAT notification permission") {
            runInBrowser {
                runCatching {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra("android.provider.extra.APP_PACKAGE", packageName)
                    )
                }.onFailure {
                    Toast.makeText(this, "Notification settings could not be opened.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        row("Data collection", "Review local browser data and privacy") {
            android.app.AlertDialog.Builder(this)
                .setTitle("Data and privacy")
                .setMessage("Bookmarks, browsing history and saved tab details are stored in this app on your device. Private tabs are excluded from regular history and saved tab backups.")
                .setPositiveButton("OK", null)
                .show()
        }

        section("Advanced")
        row("Extensions", "Browser add-ons are not supported yet", "COMING SOON", false)
        row("Open links in apps", "External app-link preferences are not available yet", "COMING SOON", false)
        row("Download Settings", "View files downloaded by BLACK CAT") {
            runInBrowser { showDownloads() }
        }
        row("Experimental features", "No experimental features are available", "COMING SOON", false)
        row("Remote improvements", "Remote configuration is not enabled", "COMING SOON", false)
        row("Remote debugging via USB", "Disabled for security", "OFF", false)

        section("About")
        val appVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
        row("About BLACK CAT", "Version $appVersion") {
            android.app.AlertDialog.Builder(this)
                .setTitle("BLACK CAT Browser")
                .setMessage("A private browser powered by GeckoView.\nVersion $appVersion")
                .setPositiveButton("OK", null)
                .show()
        }
        row("Rate on Google Play", "Store listing is not published yet", "COMING SOON", false)

        setContentView(screen)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
    }


    private fun showCustomizeSettings(returnToSettings: Boolean = false) {
        settingsScreenVisible = true
        customizeScreenVisible = true
        customizeReturnToSettings = returnToSettings

        val light = isLightAppearance()
        val backgroundColor = if (light) 0xFFF5F4F6.toInt() else 0xFF1F1D20.toInt()
        val cardColor = if (light) 0xFFFFFFFF.toInt() else 0xFF302E32.toInt()
        val dividerColor = if (light) 0xFFE4E1E5.toInt() else 0xFF403D42.toInt()
        val textColor = primaryTextColor()
        val secondary = secondaryTextColor()

        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            contentDescription = "Back"
            setOnClickListener { closeSettingsScreen() }
        }, LinearLayout.LayoutParams(dp(52), dp(60)))
        toolbar.addView(TextView(this).apply {
            text = "Customize"
            textSize = 25f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(textColor)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, dp(60), 1f))
        screen.addView(toolbar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(content, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        screen.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        fun section(label: String) {
            content.addView(TextView(this).apply {
                text = label
                textSize = 14f
                letterSpacing = 0.04f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(textColor)
                setPadding(dp(16), dp(22), dp(8), dp(10))
            })
        }
        fun divider() {
            content.addView(View(this).apply { setBackgroundColor(dividerColor) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(16)
                })
        }
        fun option(
            title: String,
            summary: String,
            key: String,
            defaultValue: String,
            values: List<Pair<String, String>>
        ) {
            val current = settings.getString(key, defaultValue) ?: defaultValue
            val selectedLabel = values.firstOrNull { it.first == current }?.second
                ?: values.first().second
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(13))
                isClickable = true
                isFocusable = true
                background = roundedBackground(cardColor, 12)
            }
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            heading.addView(TextView(this).apply {
                text = title
                textSize = 16f
                setTextColor(textColor)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            heading.addView(TextView(this).apply {
                text = "◉  " + selectedLabel
                textSize = 13f
                setTextColor(accentColor())
                gravity = Gravity.END
            })
            item.addView(heading)
            item.addView(TextView(this).apply {
                text = summary
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp(5), 0, 0)
            })
            item.setOnClickListener {
                val labels = values.map { it.second }.toTypedArray()
                val selected = values.indexOfFirst { it.first == current }.coerceAtLeast(0)
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle(title)
                    .setSingleChoiceItems(labels, selected) { dialog, which ->
                        settings.edit().putString(key, values[which].first).apply()
                        dialog.dismiss()
                        if (key == "theme_mode" || key == "theme_accent") {
                            // Rebuild every browser surface so theme and accent changes are
                            // applied consistently, then return to the same Customize screen.
                            settings.edit()
                                .putBoolean("reopen_customize_after_recreate", true)
                                .putBoolean("customize_return_to_settings", returnToSettings)
                                .apply()
                            recreate()
                        } else {
                            applyBrowserChromeLayout()
                            showCustomizeSettings(returnToSettings)
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            content.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(2) })
            divider()
        }
        fun toggle(title: String, summary: String, key: String, defaultValue: Boolean) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(13), dp(12), dp(13))
                background = roundedBackground(cardColor, 12)
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 16f
                setTextColor(textColor)
            })
            labels.addView(TextView(this).apply {
                text = summary
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp(4), dp(8), 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val control = Switch(this).apply {
                isChecked = settings.getBoolean(key, defaultValue)
                thumbTintList = android.content.res.ColorStateList.valueOf(
                    if (isChecked) accentColor() else secondary
                )
                setOnCheckedChangeListener { _, checked ->
                    settings.edit().putBoolean(key, checked).apply()
                    when (key) {
                        "show_tab_bar" -> applyBrowserChromeLayout()
                        "shake_to_summarize" -> {
                            if (checked) registerShakeDetection() else unregisterShakeDetection()
                        }
                    }
                }
            }
            item.addView(control)
            item.setOnClickListener { control.isChecked = !control.isChecked }
            content.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(2) })
            divider()
        }

        section("App icon")
        val iconItem = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBackground(cardColor, 12)
            isClickable = true
            isFocusable = true
            setOnClickListener { showAppIconPicker() }
        }
        iconItem.addView(TextView(this).apply {
            text = "Select app icon"
            textSize = 16f
            setTextColor(textColor)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        iconItem.addView(TextView(this).apply {
            text = when (settings.getString("app_icon", "original")) {
                "classic", "original" -> "Original"
                "retro_web" -> "Retro Web"
                "pixel_paws" -> "Pixel Paws"
                "cuddle" -> "Cuddle"
                "flame" -> "Flame"
                "minimal" -> "Minimal"
                "momo" -> "Momo"
                "cool" -> "Cool"
                "default" -> "Default"
                "light" -> "Light"
                "green" -> "Green"
                "blue" -> "Blue"
                "purple" -> "Purple"
                "dark_purple" -> "Dark Purple"
                "sunrise" -> "Sunrise"
                "golden_hour" -> "Golden Hour"
                "sunset" -> "Sunset"
                "blue_hour" -> "Blue Hour"
                "twilight" -> "Twilight"
                "midnight" -> "Midnight"
                "northern_lights" -> "Northern Lights"
                else -> "Original"
            }
            textSize = 13f
            setTextColor(secondary)
        })
        content.addView(iconItem)
        divider()

        section("Theme")
        option("Theme", "Choose Light, Dark, or follow your Android device theme.",
            "theme_mode", "dark", listOf(
                "light" to "Light",
                "dark" to "Dark",
                "system" to "Follow device theme"
            ))
        option("Accent color", "Choose the highlight color used by browser controls.",
            "theme_accent", "aqua", listOf(
                "aqua" to "Aqua",
                "sky" to "Sky",
                "twilight" to "Twilight",
                "sunset" to "Sunset",
                "lava" to "Lava",
                "obsidian" to "Obsidian"
            ))

        section("Address bar")
        option("Address bar location", "Place the address and search field at the top or bottom.",
            "address_bar_location", "top", listOf(
                "top" to "Top",
                "bottom" to "Bottom"
            ))

        section("Tab bar display")
        toggle("Show tab bar", "Show a row of open tabs beside the browser toolbar.",
            "show_tab_bar", false)

        section("Toolbar layout")
        option("Toolbar layout", "Simple keeps the compact controls; Expanded uses larger controls.",
            "toolbar_layout", "simple", listOf(
                "simple" to "Simple",
                "expanded" to "Expanded"
            ))

        section("Toolbar shortcut")
        option("Select a shortcut", "Choose what the shortcut button beside the address bar does.",
            "toolbar_shortcut", "new_tab", listOf(
                "new_tab" to "Open a new tab",
                "share" to "Share",
                "bookmark" to "Add bookmark",
                "translate" to "Translate",
                "homepage" to "Homepage",
                "back" to "Back",
                "summarize" to "Summarize pages",
                "none" to "None"
            ))

        section("Gestures")
        toggle("Pull to refresh", "Pull down from the top of a page to reload it.",
            "pull_to_refresh", true)
        toggle("Scroll to hide toolbar", "Hide the address bar while scrolling down; reveal it while scrolling up.",
            "scroll_hide_toolbar", true)
        toggle("Swipe address bar sideways to switch tabs", "Swipe left or right across the address field to change tabs.",
            "swipe_address_tabs", true)
        toggle("Swipe toolbar vertically to see open tabs", "Swipe up or down on the address field to open the tab switcher.",
            "swipe_toolbar_tabs", true)
        toggle("Shake to summarize", "Shake your phone to create an on-device extractive summary of the current page.",
            "shake_to_summarize", false)

        setContentView(screen)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
    }

    private fun applyBrowserChromeLayout() {
        if (!::browserRoot.isInitialized || !::navigationBar.isInitialized ||
            !::suggestionPanel.isInitialized || !::tabBarContainer.isInitialized ||
            !::bottomBar.isInitialized
        ) return

        val expanded = settings.getString("toolbar_layout", "simple") == "expanded"
        navigationBar.setPadding(
            dp(if (expanded) 7 else 10),
            dp(if (expanded) 10 else 8),
            dp(if (expanded) 7 else 10),
            dp(if (expanded) 10 else 8)
        )
        addressBar.layoutParams = addressBar.layoutParams.apply {
            height = dp(if (expanded) 56 else 48)
        }
        val buttonWidth = dp(if (expanded) 50 else 44)
        for (index in 0 until navigationBar.childCount) {
            val child = navigationBar.getChildAt(index)
            if (child !== addressBar) {
                child.layoutParams = child.layoutParams.apply {
                    width = if (child === forwardButton) dp(40) else buttonWidth
                    height = dp(if (expanded) 52 else 46)
                }
            }
        }
        refreshToolbarShortcut()
        refreshTabStrip()

        browserRoot.removeView(navigationBar)
        browserRoot.removeView(suggestionPanel)
        browserRoot.removeView(tabBarContainer)
        if (settings.getString("address_bar_location", "top") == "bottom") {
            val index = browserRoot.indexOfChild(bottomBar).coerceAtLeast(0)
            browserRoot.addView(navigationBar, index)
            browserRoot.addView(suggestionPanel, index + 1)
            browserRoot.addView(tabBarContainer, index + 2)
        } else {
            browserRoot.addView(navigationBar, 0)
            browserRoot.addView(suggestionPanel, 1)
            browserRoot.addView(tabBarContainer, 2)
        }
    }

    private fun refreshToolbarShortcut() {
        if (!::toolbarShortcutButton.isInitialized) return
        val action = settings.getString("toolbar_shortcut", "new_tab") ?: "new_tab"
        val expanded = settings.getString("toolbar_layout", "simple") == "expanded"
        val icon = when (action) {
            "share" -> "↗"
            "bookmark" -> "☆"
            "translate" -> "文"
            "homepage" -> "⌂"
            "back" -> "‹"
            "summarize" -> "✦"
            "none" -> ""
            else -> "+"
        }
        val label = when (action) {
            "share" -> "Share"
            "bookmark" -> "Bookmark"
            "translate" -> "Translate"
            "homepage" -> "Home"
            "back" -> "Back"
            "summarize" -> "Summary"
            "none" -> "None"
            else -> "New tab"
        }
        toolbarShortcutButton.text = if (expanded && action != "none") label else icon
        toolbarShortcutButton.contentDescription = label
        toolbarShortcutButton.visibility = if (action == "none") View.GONE else View.VISIBLE
    }

    private fun performToolbarShortcut() {
        val action = settings.getString("toolbar_shortcut", "new_tab") ?: "new_tab"
        val url = activeTab()?.url.orEmpty()
        when (action) {
            "share" -> {
                if (url.isBlank() || url == homeUrl) {
                    Toast.makeText(this, "No page to share yet.", Toast.LENGTH_SHORT).show()
                    return
                }
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url)
                }
                runCatching { startActivity(Intent.createChooser(share, "Share page")) }
                    .onFailure { Toast.makeText(this, "Sharing is not available.", Toast.LENGTH_SHORT).show() }
            }
            "bookmark" -> bookmarkCurrentPage()
            "translate" -> {
                if (url.isBlank() || url == homeUrl) {
                    Toast.makeText(this, "Open a page before translating it.", Toast.LENGTH_SHORT).show()
                    return
                }
                navigate("https://translate.google.com/translate?sl=auto&tl=en&u=" + Uri.encode(url))
            }
            "homepage" -> navigateHome()
            "back" -> {
                if (activeTab()?.session?.canGoBack == true) activeTab()?.session?.goBack()
            }
            "summarize" -> summarizeCurrentPage()
            "none" -> Unit
            else -> openTab(homeUrl)
        }
    }

    private fun refreshTabStrip() {
        if (!::tabBar.isInitialized || !::tabBarContainer.isInitialized) return
        tabBar.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val title = tab.title.ifBlank { "Tab " + (index + 1) }
            val chip = TextView(this).apply {
                text = (index + 1).toString() + "  " + title.take(18)
                textSize = 12f
                gravity = Gravity.CENTER
                setSingleLine(true)
                setTextColor(if (index == activeIndex) 0xFF17131D.toInt() else primaryTextColor())
                background = roundedBackground(
                    if (index == activeIndex) accentColor() else raisedSurfaceColor(), 14
                )
                setPadding(dp(13), dp(8), dp(13), dp(8))
                setOnClickListener {
                    activeIndex = index
                    showActiveTab()
                }
            }
            tabBar.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)
            ).apply { marginEnd = dp(7) })
        }
        tabBarContainer.visibility = if (
            settings.getBoolean("show_tab_bar", false) && tabs.isNotEmpty()
        ) View.VISIBLE else View.GONE
    }

    private fun installAddressBarGestures() {
        var startX = 0f
        var startY = 0f
        addressBar.setOnTouchListener { _, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    false
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (kotlin.math.abs(dx) > dp(64) &&
                        settings.getBoolean("swipe_address_tabs", true)
                    ) {
                        switchTabByGesture(if (dx < 0) 1 else -1)
                        true
                    } else if (kotlin.math.abs(dy) > dp(64) &&
                        settings.getBoolean("swipe_toolbar_tabs", true)
                    ) {
                        showTabs()
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    private fun switchTabByGesture(direction: Int) {
        if (tabs.size < 2) return
        val target = (activeIndex + direction).coerceIn(0, tabs.lastIndex)
        if (target != activeIndex) {
            activeIndex = target
            showActiveTab()
        }
    }

    private fun installPageGestures(page: View) {
        var startY = 0f
        var lastY = 0f
        var refreshTriggered = false
        var toolbarChanged = false
        page.setOnTouchListener { _, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    lastY = startY
                    refreshTriggered = false
                    toolbarChanged = false
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val currentY = event.rawY
                    val total = currentY - startY
                    val delta = currentY - lastY
                    lastY = currentY
                    if (!refreshTriggered && settings.getBoolean("pull_to_refresh", true) &&
                        startY < dp(110) && total > dp(105)
                    ) {
                        refreshTriggered = true
                        activeTab()?.session?.reload()
                    }
                    if (!toolbarChanged && settings.getBoolean("scroll_hide_toolbar", true) &&
                        kotlin.math.abs(total) > dp(65) && kotlin.math.abs(delta) > dp(2)
                    ) {
                        toolbarChanged = true
                        navigationBar.visibility = if (total < 0) View.GONE else View.VISIBLE
                    }
                    false
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> false
                else -> false
            }
        }
    }



    private fun showAppIconPicker() {
        // Every option reuses the exact same original BLACK CAT artwork.
        // Only the adaptive-icon background resource and display name vary.
        val options = listOf(
            Triple("original", "Original", "Featured"),
            Triple("retro_web", "Retro Web", "Featured"),
            Triple("pixel_paws", "Pixel Paws", "Featured"),
            Triple("cuddle", "Cuddle", "Featured"),
            Triple("flame", "Flame", "Featured"),
            Triple("minimal", "Minimal", "Featured"),
            Triple("momo", "Momo", "Featured"),
            Triple("cool", "Cool", "Featured"),
            Triple("default", "Default", "Solid colors"),
            Triple("light", "Light", "Solid colors"),
            Triple("green", "Green", "Solid colors"),
            Triple("blue", "Blue", "Solid colors"),
            Triple("purple", "Purple", "Solid colors"),
            Triple("dark_purple", "Dark Purple", "Solid colors"),
            Triple("sunrise", "Sunrise", "Gradients"),
            Triple("golden_hour", "Golden Hour", "Gradients"),
            Triple("sunset", "Sunset", "Gradients"),
            Triple("blue_hour", "Blue Hour", "Gradients"),
            Triple("twilight", "Twilight", "Gradients"),
            Triple("midnight", "Midnight", "Gradients"),
            Triple("northern_lights", "Northern Lights", "Gradients")
        )
        val ids = options.map { it.first }
        val selectedId = settings.getString("app_icon", "original")
        val selected = ids.indexOf(selectedId).let { if (it < 0) 0 else it }
        val aliases = linkedMapOf(
            "original" to "IconClassic",
            "retro_web" to "IconRetroWeb",
            "pixel_paws" to "IconPixelPaws",
            "cuddle" to "IconCuddle",
            "flame" to "IconFlame",
            "minimal" to "IconMinimal",
            "momo" to "IconMomo",
            "cool" to "IconCool",
            "default" to "IconDefault",
            "light" to "IconLight",
            "green" to "IconGreen",
            "blue" to "IconBlue",
            "purple" to "IconPurple",
            "dark_purple" to "IconDarkPurple",
            "sunrise" to "IconSunrise",
            "golden_hour" to "IconGoldenHour",
            "sunset" to "IconSunset",
            "blue_hour" to "IconBlueHour",
            "twilight" to "IconTwilight",
            "midnight" to "IconMidnight",
            "northern_lights" to "IconNorthernLights",
            "legacy_neon" to "IconNeon"
        )
        val primaryTextColor = if (isLightAppearance()) 0xFF171717.toInt() else 0xFFFFFFFF.toInt()
        val secondaryTextColor = if (isLightAppearance()) 0xFF666666.toInt() else 0xFFAAAAAA.toInt()
        val list = android.widget.ListView(this).apply {
            dividerHeight = dp(1)
            adapter = object : android.widget.BaseAdapter() {
                override fun getCount(): Int = options.size
                override fun getItem(position: Int): Any = options[position]
                override fun getItemId(position: Int): Long = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val option = options[position]
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(16), dp(7), dp(16), dp(7))
                        minimumHeight = dp(64)
                    }
                    val preview = android.widget.ImageView(this@MainActivity).apply {
                        val resourceId = resources.getIdentifier(
                            "ic_app_icon_${option.first}", "drawable", packageName
                        )
                        if (resourceId != 0) setImageResource(resourceId)
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                        contentDescription = "${option.second} app icon preview"
                    }
                    row.addView(preview, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                        rightMargin = dp(14)
                    })
                    val textColumn = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    textColumn.addView(TextView(this@MainActivity).apply {
                        text = option.second
                        textSize = 16f
                        setTextColor(primaryTextColor)
                    })
                    textColumn.addView(TextView(this@MainActivity).apply {
                        text = option.third
                        textSize = 12f
                        setTextColor(secondaryTextColor)
                    })
                    row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(android.widget.RadioButton(this@MainActivity).apply {
                        isChecked = position == selected
                        isClickable = false
                        isFocusable = false
                    })
                    return row
                }
            }
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Choose app icon")
            .setView(list)
            .setNegativeButton("Cancel", null)
            .create()
        list.setOnItemClickListener { _, _, which, _ ->
            val chosen = ids[which]
            runCatching {
                aliases.values.forEach { className ->
                    val component = android.content.ComponentName(packageName, "$packageName.$className")
                    packageManager.setComponentEnabledSetting(
                        component,
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        android.content.pm.PackageManager.DONT_KILL_APP
                    )
                }
                val chosenClass = aliases.getValue(chosen)
                val chosenComponent = android.content.ComponentName(packageName, "$packageName.$chosenClass")
                packageManager.setComponentEnabledSetting(
                    chosenComponent,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP
                )
                settings.edit().putString("app_icon", chosen).apply()
                dialog.dismiss()
                Toast.makeText(this, options[which].second + " theme selected. Your launcher may take a moment to refresh.", Toast.LENGTH_LONG).show()
                showCustomizeSettings(customizeReturnToSettings)
            }.onFailure {
                Toast.makeText(this, "Could not change the launcher icon: " + (it.localizedMessage ?: "unknown error"), Toast.LENGTH_LONG).show()
            }
        }
        dialog.show()
    }

    private fun summarizeCurrentPage() {
        val tab = activeTab()
        if (tab == null || tab.url.isBlank() || tab.url == homeUrl) {
            Toast.makeText(this, "Open a webpage before creating a summary.", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Reading page text…", Toast.LENGTH_SHORT).show()
        val script = """(() => JSON.stringify({
            title: document.title || location.hostname,
            text: (document.body ? document.body.innerText : "").slice(0, 24000),
            url: location.href
        }))()"""
        tab.session.evaluateJavaScript(script) { raw ->
            runOnUiThread {
                if (isFinishing || isDestroyed || activeTab()?.id != tab.id) return@runOnUiThread
                if (raw.isNullOrBlank()) {
                    Toast.makeText(
                        this,
                        "Page summary is unavailable: GeckoView does not expose page JavaScript to this browser yet.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                val page = runCatching { JSONObject(raw) }.getOrNull()
                val title = page?.optString("title").orEmpty().ifBlank { "Page summary" }
                val body = page?.optString("text").orEmpty().replace(Regex("\\s+"), " ").trim()
                if (body.length < 180) {
                    Toast.makeText(this, "Not enough readable page text to summarize.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val summaryText = createExtractiveSummary(body)
                val summaryWithUrl = "$title\n\n$summaryText\n\nOn-device extractive summary • " + tab.url
                android.app.AlertDialog.Builder(this)
                    .setTitle("Page summary")
                    .setMessage(summaryWithUrl)
                    .setPositiveButton("Copy") { _, _ ->
                        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Page summary", "$title\n\n$summaryText"))
                        Toast.makeText(this, "Summary copied.", Toast.LENGTH_SHORT).show()
                    }
                    .setNeutralButton("Share") { _, _ ->
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, summaryWithUrl)
                        }
                        startActivity(Intent.createChooser(share, "Share summary"))
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
    }

    private fun createExtractiveSummary(text: String): String {
        val sentences = Regex("(?<=[.!?])\\s+").split(text)
            .map { it.trim() }.filter { it.length in 35..420 }
        if (sentences.isEmpty()) return text.take(900)
        val words = Regex("[\\p{L}\\p{N}]{3,}")
        val stopWords = setOf("the", "and", "for", "that", "with", "this", "from", "are", "was", "were", "have", "has", "had", "but", "not", "you", "your", "their", "they", "will", "can", "its", "into", "about", "than", "then", "when", "where", "which", "what", "who", "how", "also", "been", "being", "our", "out", "all", "one", "two")
        val frequencies = mutableMapOf<String, Int>()
        sentences.forEach { sentence ->
            words.findAll(sentence.lowercase()).forEach { match ->
                val word = match.value
                if (word !in stopWords) frequencies[word] = (frequencies[word] ?: 0) + 1
            }
        }
        return sentences.mapIndexed { index, sentence ->
            val terms = words.findAll(sentence.lowercase()).map { it.value }.filter { frequencies.containsKey(it) }.toList()
            val lexical = if (terms.isEmpty()) 0.0 else terms.sumOf { frequencies[it] ?: 0 }.toDouble() / terms.size
            val position = if (index == 0) 1.25 else if (index < 3) 1.12 else 1.0
            Triple(index, sentence, lexical * position * if (sentence.length > 240) 0.82 else 1.0)
        }.sortedByDescending { it.third }.take(5).sortedBy { it.first }
            .joinToString("\n\n") { it.second }
    }

    private fun registerShakeDetection() {
        // Keep registration in sync when the option changes while Customize is open.
        unregisterShakeDetection()
        if (!settings.getBoolean("shake_to_summarize", false)) return
        val manager = sensorManager ?: (getSystemService(SENSOR_SERVICE) as? SensorManager)?.also { sensorManager = it } ?: return
        val sensor = accelerometer ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.also { accelerometer = it } ?: return
        lastAccelerometerAt = 0L
        lastAccelX = 0f
        lastAccelY = 0f
        lastAccelZ = 0f
        manager.registerListener(shakeListener, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    private fun unregisterShakeDetection() { sensorManager?.unregisterListener(shakeListener) }

    private val shakeListener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(event: SensorEvent) {
            val now = System.currentTimeMillis()
            if (now - lastAccelerometerAt < 90L) return
            lastAccelerometerAt = now
            val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
            val delta = kotlin.math.abs(x + y + z - lastAccelX - lastAccelY - lastAccelZ)
            lastAccelX = x; lastAccelY = y; lastAccelZ = z
            if (delta > 24f && now - lastShakeAt > 2500L && settings.getBoolean("shake_to_summarize", false)) {
                lastShakeAt = now
                summarizeCurrentPage()
            }
        }
    }

    private fun showAppearanceSettings() {
        val names = arrayOf("Aqua", "Sky", "Twilight", "Sunset", "Lava", "Obsidian")
        val ids = arrayOf("aqua", "sky", "twilight", "sunset", "lava", "obsidian")
        val selected = ids.indexOf(settings.getString("theme_accent", "aqua")).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle("Choose accent color")
            .setSingleChoiceItems(names, selected) { dialog, which ->
                settings.edit().putString("theme_accent", ids[which]).apply()
                dialog.dismiss()
                showSettingsScreen()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showThemeModeSettings() {
        val modes = arrayOf("Dark", "Light", "Follow device theme")
        val ids = arrayOf("dark", "light", "system")
        val selected = ids.indexOf(settings.getString("theme_mode", "dark")).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle("Choose appearance")
            .setSingleChoiceItems(modes, selected) { dialog, which ->
                settings.edit().putString("theme_mode", ids[which]).apply()
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPrivacySettings() {
        val items = arrayOf(
            "Tracking protection is enabled",
            "Open a new private tab",
            "Clear browsing data",
            "Export encrypted backup",
            "Import encrypted backup"
        )
        android.app.AlertDialog.Builder(this)
            .setTitle("Privacy & security")
            .setMessage("BLACK CAT uses GeckoView tracking protection. Private tabs are not added to regular history or tab backups.")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> Toast.makeText(this, "Tracking protection is enabled for GeckoView sessions.", Toast.LENGTH_LONG).show()
                    1 -> openTab(homeUrl, privateMode = true)
                    2 -> confirmClearAllBrowsingData()
                    3 -> showBackupExportDialog()
                    4 -> showBackupImportDialog()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun activeTab(): BrowserTab? = tabs.getOrNull(activeIndex)

    private fun restoreOpenTabs() {
        val savedTabs = dataStore.openTabs()
        val openingScreen = settings.getString("homepage_opening_screen", "last_tab") ?: "last_tab"
        val lastBackgroundedAt = settings.getLong("last_backgrounded_at", System.currentTimeMillis())
        val inactiveForFourHours = lastBackgroundedAt > 0L &&
            System.currentTimeMillis() - lastBackgroundedAt >= 4L * 60L * 60L * 1000L
        val shouldOpenHome = openingScreen == "homepage" ||
            (openingScreen == "homepage_after_four_hours" && inactiveForFourHours)
        settings.edit().putLong("last_backgrounded_at", 0L).apply()

        if (savedTabs.isEmpty()) {
            val firstUrl = if (shouldOpenHome) homeUrl else (settings.getString("last_url", homeUrl) ?: homeUrl)
            openTab(firstUrl)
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
        if (shouldOpenHome) openTab(homeUrl)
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
                    if (activeTab()?.id == target.id) { addressBar.setText(url); updateHomeVisibility() }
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
                    refreshTabStrip()
                    if (activeTab()?.id == target.id) {
                        tabsButton.text = "▢\n" + tabs.size.toString()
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
        installPageGestures(session.view)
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
        ensureHomePanelAttached()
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
        ensureHomePanelAttached()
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
        // A pending completion from the previous tab must not populate this tab's suggestions.
        hideAddressSuggestions()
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
        refreshTabStrip()
        addressBar.hint = if (tab.isPrivate) "Private browsing" else "Search or enter website"
        tabsButton.text = "▢\n" + tabs.size.toString()
        val engineName = engineRegistry.available().firstOrNull { it.id == tab.engineId }?.displayName
            ?: tab.engineId
        statusButton.text = "BLACK CAT • $engineName"
        backButton.isEnabled = tab.session.canGoBack
        forwardButton.isEnabled = tab.session.canGoForward
        updateHomeVisibility()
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
        hideAddressSuggestions()
        when (val result = OmniboxResolver.resolve(input, searchRegistry.active())) {
            is OmniboxResult.Navigate -> {
                prepareForPageNavigation()
                activeTab()?.session?.loadUrl(result.url) ?: openTab(result.url)
            }
            is OmniboxResult.Search -> {
                if (activeTab()?.isPrivate != true) rememberRecentSearch(input.trim())
                prepareForPageNavigation()
                activeTab()?.session?.loadUrl(result.url) ?: openTab(result.url)
            }
            is OmniboxResult.Invalid ->
                Toast.makeText(this, result.reason, Toast.LENGTH_SHORT).show()
        }
    }

    private fun rememberRecentSearch(query: String) {
        if (query.isBlank()) return
        val existing = recentSearches()
        val updated = (listOf(query.take(160)) + existing.filterNot { it.equals(query, true) }).take(20)
        val encoded = JSONArray()
        updated.forEach(encoded::put)
        settings.edit().putString("recent_searches", encoded.toString()).apply()
    }

    private fun recentSearches(): List<String> = runCatching {
        val array = JSONArray(settings.getString("recent_searches", "[]") ?: "[]")
        (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
    }.getOrDefault(emptyList())

    private fun hideAddressSuggestions() {
        suggestionRequestGate.advance()
        pendingSuggestionTask?.let(suggestionHandler::removeCallbacks)
        pendingSuggestionTask = null
        if (::suggestionPanel.isInitialized) {
            suggestionPanel.removeAllViews()
            suggestionPanel.visibility = View.GONE
        }
    }

    private fun scheduleAddressSuggestions(query: String) {
        // Invalidate queued or in-flight results as soon as the text/tab changes.
        suggestionRequestGate.advance()
        if (!::suggestionPanel.isInitialized) return
        pendingSuggestionTask?.let(suggestionHandler::removeCallbacks)
        if (query.isBlank() || !addressBar.hasFocus() || settingsScreenVisible) {
            hideAddressSuggestions()
            return
        }
        val task = Runnable { loadAddressSuggestions(query.trim()) }
        pendingSuggestionTask = task
        suggestionHandler.postDelayed(task, 240)
    }

    private fun loadAddressSuggestions(query: String) {
        val token = suggestionRequestGate.advance()
        val privateSession = activeTab()?.isPrivate == true
        val local = mutableListOf<String>()
        if (!privateSession) {
            if (settings.getBoolean("autocomplete_urls", true) && settings.getBoolean("search_history", true)) {
                local += dataStore.history().filter { it.contains(query, true) }.take(3)
            }
            if (settings.getBoolean("autocomplete_urls", true) && settings.getBoolean("search_bookmarks", true)) {
                local += dataStore.bookmarks().filter { it.contains(query, true) }.take(3)
            }
            if (settings.getBoolean("show_recent_searches", true)) {
                local += recentSearches().filter { it.contains(query, true) }.take(3)
            }
        }
        renderAddressSuggestions(local.distinct().take(6))

        val enabled = settings.getBoolean("show_search_suggestions", true)
        val privateAllowed = !privateSession || settings.getBoolean("suggestions_in_private", false)
        if (!enabled || !privateAllowed) return
        val endpoint = searchSuggestionEndpoint(searchRegistry.activeProviderId, query) ?: return
        suggestionExecutor.execute {
            // Avoid sending a stale query if this task waited behind a newer request.
            if (!suggestionRequestGate.isCurrent(token)) return@execute
            val remote = fetchSearchSuggestions(endpoint, searchRegistry.activeProviderId)
            runOnUiThread {
                if (!suggestionRequestGate.isCurrent(token) || !addressBar.hasFocus() || settingsScreenVisible) return@runOnUiThread
                renderAddressSuggestions((local + remote).distinct().take(7))
            }
        }
    }

    private fun searchSuggestionEndpoint(providerId: String, query: String): String? {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        return when (providerId) {
            "google" -> "https://suggestqueries.google.com/complete/search?client=firefox&q=$encoded"
            "bing" -> "https://api.bing.com/osjson.aspx?query=$encoded"
            "duckduckgo" -> "https://ac.duckduckgo.com/ac/?q=$encoded&type=list"
            else -> null
        }
    }

    private fun fetchSearchSuggestions(endpoint: String, providerId: String): List<String> {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 2500
                setRequestProperty("User-Agent", "BLACK-CAT-Browser/1.0")
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode !in 200..299) return emptyList()
            val body = connection.inputStream.bufferedReader().use { it.readText().take(256 * 1024) }
            val json = JSONArray(body)
            val results = mutableListOf<String>()
            if (providerId == "duckduckgo") {
                for (index in 0 until json.length()) {
                    val phrase = json.optJSONObject(index)?.optString("phrase").orEmpty()
                    if (phrase.isNotBlank()) results.add(phrase)
                }
            } else {
                val suggestions = json.optJSONArray(1) ?: JSONArray()
                for (index in 0 until suggestions.length()) {
                    val value = suggestions.optString(index)
                    if (value.isNotBlank()) results.add(value)
                }
            }
            results.take(6)
        } catch (_: Exception) {
            emptyList()
        } finally {
            connection?.disconnect()
        }
    }

    private fun renderAddressSuggestions(items: List<String>) {
        if (!::suggestionPanel.isInitialized) return
        suggestionPanel.removeAllViews()
        if (items.isEmpty() || !addressBar.hasFocus()) {
            suggestionPanel.visibility = View.GONE
            return
        }
        items.take(7).forEach { value ->
            val item = TextView(this).apply {
                text = "⌕   $value"
                textSize = 14f
                setTextColor(primaryTextColor())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    addressBar.setText(value)
                    addressBar.setSelection(addressBar.text.length)
                    navigate(value)
                }
            }
            suggestionPanel.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        suggestionPanel.visibility = View.VISIBLE
    }

    private fun prepareForPageNavigation() {
        homePanel.visibility = View.GONE
        navigationBar.visibility = View.VISIBLE
        statusButton.visibility = View.VISIBLE
        activeTab()?.session?.view?.visibility = View.VISIBLE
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


    private fun showTabSettings() {
        settingsScreenVisible = true
        val backgroundColor = if (isLightAppearance()) 0xFFF5F4F6.toInt() else 0xFF1F1D20.toInt()
        val dividerColor = if (isLightAppearance()) 0xFFE4E1E5.toInt() else 0xFF403D42.toInt()
        val textColor = primaryTextColor()
        val secondary = secondaryTextColor()
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            contentDescription = "Back"
            setOnClickListener { showSettingsScreen() }
        }, LinearLayout.LayoutParams(dp(52), dp(60)))
        toolbar.addView(TextView(this).apply {
            text = "Tabs"
            textSize = 25f
            setTextColor(textColor)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, dp(60), 1f))
        screen.addView(toolbar)
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(28))
        }
        scroll.addView(content)
        screen.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun section(label: String) {
            content.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(textColor)
                setPadding(dp(16), dp(22), dp(8), dp(12))
            })
        }
        fun divider() {
            content.addView(View(this).apply { setBackgroundColor(dividerColor) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { marginStart = dp(16) })
        }
        fun choice(title: String, summary: String, key: String, values: List<Pair<String, String>>, defaultValue: String) {
            val current = settings.getString(key, defaultValue) ?: defaultValue
            val selectedName = values.firstOrNull { it.first == current }?.second ?: values.first().second
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val labels = values.map { it.second }.toTypedArray()
                    val selected = values.indexOfFirst { it.first == current }.coerceAtLeast(0)
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle(title)
                        .setSingleChoiceItems(labels, selected) { dialog, which ->
                            settings.edit().putString(key, values[which].first).apply()
                            dialog.dismiss()
                            showTabSettings()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            item.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(textColor) })
            item.addView(TextView(this).apply {
                text = "$summary\n$selectedName"
                textSize = 13f
                setTextColor(secondary)
                setPadding(0, dp(4), 0, 0)
            })
            content.addView(item)
            divider()
        }
        fun toggle(title: String, summary: String, key: String, defaultValue: Boolean) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(12), dp(14))
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(textColor) })
            labels.addView(TextView(this).apply {
                text = summary
                textSize = 13f
                setTextColor(secondary)
                setPadding(0, dp(3), dp(8), 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val control = Switch(this).apply {
                isChecked = settings.getBoolean(key, defaultValue)
                thumbTintList = android.content.res.ColorStateList.valueOf(if (isChecked) accentColor() else secondary)
                setOnCheckedChangeListener { _, checked -> settings.edit().putBoolean(key, checked).apply() }
            }
            item.addView(control)
            item.setOnClickListener { control.isChecked = !control.isChecked }
            content.addView(item)
            divider()
        }

        section("Tab layout")
        choice("Tab layout", "Choose how your open tabs are displayed.", "tab_layout",
            listOf("list" to "List", "grid" to "Grid"), "grid")
        section("Close tabs")
        choice("Close tabs", "Automatically close old tabs when the browser starts.",
            "tab_close_policy", listOf("never" to "Never", "day" to "After one day",
                "week" to "After one week", "month" to "After one month"), "never")
        section("Tab organization")
        toggle("Inactive tabs", "Move tabs you have not viewed for two weeks to the inactive section.", "inactive_tabs_enabled", true)
        toggle("Tab groups", "Organize tabs into groups you can name and save.", "tab_groups_enabled", true)
        section("Privacy report")
        toggle("Enable privacy report", "Show a privacy summary for supported browsing protection events.", "privacy_report_enabled", true)

        setContentView(screen)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
    }


    private fun showHomepageSettings(returnToSettings: Boolean = false) {
        settingsScreenVisible = true
        val backgroundColor = if (isLightAppearance()) 0xFFF5F4F6.toInt() else 0xFF1F1D20.toInt()
        val dividerColor = if (isLightAppearance()) 0xFFE4E1E5.toInt() else 0xFF403D42.toInt()
        val textColor = primaryTextColor()
        val secondary = secondaryTextColor()

        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"
            textSize = 43f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            contentDescription = "Back"
            setOnClickListener {
                if (returnToSettings) showSettingsScreen() else closeSettingsScreen()
            }
        }, LinearLayout.LayoutParams(dp(58), dp(72)))
        toolbar.addView(TextView(this).apply {
            text = "Homepage"
            textSize = 31f
            setTextColor(textColor)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, dp(72), 1f))
        screen.addView(toolbar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(5), dp(20), dp(34))
        }
        scroll.addView(content)
        screen.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        fun section(label: String, topPadding: Int = 19) {
            content.addView(TextView(this).apply {
                text = label
                textSize = 17f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(textColor)
                setPadding(0, dp(topPadding), 0, dp(10))
            })
        }

        fun addDivider(topMargin: Int = 0) {
            content.addView(View(this).apply { setBackgroundColor(dividerColor) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    if (topMargin > 0) this.topMargin = dp(topMargin)
                })
        }

        fun settingLabel(title: String, summary: String): TextView =
            TextView(this).apply {
                text = title
                textSize = 22f
                setTextColor(textColor)
                contentDescription = if (summary.isBlank()) title else "$title. $summary"
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 2
            }

        fun addSwitch(title: String, summary: String, key: String, defaultValue: Boolean) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(13), dp(2), dp(13))
                minimumHeight = dp(82)
            }
            row.addView(settingLabel(title, summary),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val control = Switch(this).apply {
                isChecked = settings.getBoolean(key, defaultValue)
                scaleX = 1.14f
                scaleY = 1.14f
                thumbTintList = android.content.res.ColorStateList.valueOf(
                    if (isChecked) accentColor() else secondary
                )
                contentDescription = "$title switch"
                setOnCheckedChangeListener { _, checked ->
                    settings.edit().putBoolean(key, checked).apply()
                    buildHomePanel()
                }
            }
            row.addView(control, LinearLayout.LayoutParams(dp(78), dp(58)))
            row.setOnClickListener { control.isChecked = !control.isChecked }
            content.addView(row)
        }

        fun addCheckbox(title: String, summary: String, key: String, defaultValue: Boolean) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(2), dp(10))
                minimumHeight = dp(72)
            }
            val control = android.widget.CheckBox(this).apply {
                isChecked = settings.getBoolean(key, defaultValue)
                scaleX = 1.16f
                scaleY = 1.16f
                buttonTintList = android.content.res.ColorStateList.valueOf(
                    if (isChecked) accentColor() else secondary
                )
                contentDescription = "$title checkbox"
                setOnCheckedChangeListener { _, checked ->
                    settings.edit().putBoolean(key, checked).apply()
                    buildHomePanel()
                }
            }
            row.addView(control, LinearLayout.LayoutParams(dp(48), dp(54)))
            row.addView(settingLabel(title, summary), LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(14) })
            row.setOnClickListener { control.isChecked = !control.isChecked }
            content.addView(row)
        }

        val wallpaperNames = arrayOf("Midnight", "Violet glow", "Ocean blue")
        val wallpaperKeys = arrayOf("midnight", "violet", "ocean")
        fun wallpaperPalette(key: String): IntArray = when (key) {
            "violet" -> intArrayOf(0xFF9D78D8.toInt(), 0xFF332044.toInt())
            "ocean" -> intArrayOf(0xFF4D9EB2.toInt(), 0xFF183441.toInt())
            else -> intArrayOf(0xFF59616F.toInt(), 0xFF1F1D20.toInt())
        }
        val selectedWallpaper = settings.getString("homepage_wallpaper", "midnight") ?: "midnight"
        val wallpaperRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(10))
            isClickable = true
            isFocusable = true
        }
        wallpaperRow.addView(settingLabel("Wallpapers", "Choose the home page background"),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val wallpaperPreview = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, wallpaperPalette(selectedWallpaper)
            ).apply { cornerRadius = dp(18).toFloat() }
            clipToOutline = true
            contentDescription = "Current wallpaper preview"
        }
        wallpaperRow.addView(wallpaperPreview, LinearLayout.LayoutParams(dp(138), dp(80)))
        wallpaperRow.setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle("Choose a wallpaper")
                .setSingleChoiceItems(
                    wallpaperNames,
                    wallpaperKeys.indexOf(selectedWallpaper).coerceAtLeast(0)
                ) { dialog, which ->
                    val chosen = wallpaperKeys[which]
                    settings.edit().putString("homepage_wallpaper", chosen).apply()
                    wallpaperPreview.background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR, wallpaperPalette(chosen)
                    ).apply { cornerRadius = dp(18).toFloat() }
                    if (::homePanel.isInitialized) {
                        homePanel.setBackgroundColor(homepageWallpaperColor())
                        buildHomePanel()
                    }
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        content.addView(wallpaperRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        addSwitch("Shortcuts", "Show quick-access tiles on the home page.",
            "homepage_shortcuts_enabled", true)
        addCheckbox("Sponsored shortcuts",
            "Sponsored placements are not served in this build.",
            "homepage_sponsored_shortcuts", true)

        addSwitch("Privacy report", "Show the privacy protection summary on the home page.",
            "homepage_privacy_report_enabled", true)
        addSwitch("Continue", "Show a link to the last page you visited.",
            "homepage_continue_enabled", false)
        addSwitch("Bookmarks", "Show saved bookmarks on the home page.",
            "homepage_bookmarks_enabled", false)
        addSwitch("Recently visited", "Show recent browsing history on the home page.",
            "homepage_recently_visited_enabled", false)
        addSwitch("Stories", "Stories feed is not connected in this build.",
            "homepage_stories_enabled", true)
        addCheckbox("Sponsored stories",
            "Sponsored placements are not served in this build.",
            "homepage_sponsored_stories", true)

        addDivider(10)
        section("Opening screen", 18)
        val openingOptions = listOf(
            "homepage" to "Homepage",
            "last_tab" to "Last tab",
            "homepage_after_four_hours" to "Homepage after four hours of inactivity"
        )
        val openingIds = mutableMapOf<String, Int>()
        val currentOpening = settings.getString("homepage_opening_screen", "last_tab") ?: "last_tab"
        val radioGroup = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        openingOptions.forEach { option ->
            val radio = android.widget.RadioButton(this).apply {
                id = View.generateViewId()
                text = option.second
                textSize = 22f
                setTextColor(textColor)
                buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
                setPadding(dp(2), dp(13), dp(6), dp(13))
                minHeight = dp(76)
                contentDescription = option.second
            }
            openingIds[option.first] = radio.id
            radioGroup.addView(radio, android.widget.RadioGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            if (option.first == currentOpening) radioGroup.check(radio.id)
        }
        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            val selected = openingIds.entries.firstOrNull { it.value == checkedId }?.key
            if (selected != null) {
                settings.edit().putString("homepage_opening_screen", selected).apply()
            }
        }
        content.addView(radioGroup)

        content.addView(TextView(this).apply {
            text = "Your choices are saved on this device."
            textSize = 13f
            setTextColor(secondary)
            setPadding(dp(2), dp(13), dp(2), dp(10))
        })

        setContentView(screen)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
    }

    private fun showTabs() {
        if (tabs.isEmpty()) return
        val light = isLightAppearance()
        val backgroundColor = if (light) 0xFFF5F4F6.toInt() else 0xFF1F1D20.toInt()
        val cardColor = if (light) 0xFFFFFFFF.toInt() else 0xFF302E32.toInt()
        val textColor = primaryTextColor()
        val secondary = secondaryTextColor()
        val dialog = android.app.Dialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(backgroundColor)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = TabOverviewText.title(tabs.size)
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(textColor)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(TextView(this).apply {
            text = "＋"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(accentColor())
            setOnClickListener { dialog.dismiss(); openTab(homeUrl) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header)
        val scroll = ScrollView(this).apply { clipToPadding = false }
        val items = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        scroll.addView(items)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val useGrid = settings.getString("tab_layout", "grid") == "grid"
        var gridRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun addTabCard(index: Int) {
            val tab = tabs[index]
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = roundedBackground(if (index == activeIndex) accentColor() else cardColor, 16)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeIndex = index
                    dialog.dismiss()
                    showActiveTab()
                }
                setOnLongClickListener {
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle("Tab options")
                        .setItems(arrayOf("Switch to tab", "Close tab", "Close other tabs")) { _, action ->
                            when (action) {
                                0 -> { activeIndex = index; dialog.dismiss(); showActiveTab() }
                                1 -> { activeIndex = index; dialog.dismiss(); closeCurrentTab() }
                                2 -> {
                                    for (other in tabs.indices.reversed()) {
                                        if (other != index) {
                                            val removed = tabs.removeAt(other)
                                            pageHost.removeView(removed.session.view)
                                            runCatching { removed.session.stop(); removed.session.destroy() }
                                        }
                                    }
                                    activeIndex = 0
                                    persistOpenTabs()
                                    dialog.dismiss()
                                    showActiveTab()
                                }
                            }
                        }.show()
                    true
                }
            }
            card.addView(TextView(this).apply {
                text = if (tab.isPrivate) "◉ Private tab" else TabOverviewText.regularTabLabel(index + 1)
                textSize = 12f
                setTextColor(if (index == activeIndex) 0xFF17131D.toInt() else secondary)
            })
            card.addView(TextView(this).apply {
                text = tab.title.ifBlank { tab.url.ifBlank { "New tab" } }
                textSize = 14f
                maxLines = 2
                setTextColor(if (index == activeIndex) 0xFF17131D.toInt() else textColor)
                setPadding(0, dp(8), 0, dp(10))
            })
            card.addView(TextView(this).apply {
                text = "×"
                textSize = 20f
                gravity = Gravity.END
                setTextColor(if (index == activeIndex) 0xFF17131D.toInt() else textColor)
                setOnClickListener { activeIndex = index; dialog.dismiss(); closeCurrentTab() }
            })
            val params = if (useGrid) LinearLayout.LayoutParams(0, dp(132), 1f) else
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(108))
            params.setMargins(dp(4), dp(4), dp(4), dp(4))
            if (useGrid) {
                gridRow.addView(card, params)
                if (gridRow.childCount == 2) {
                    items.addView(gridRow)
                    gridRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                }
            } else {
                items.addView(card, params)
            }
        }
        tabs.indices.forEach { addTabCard(it) }
        if (useGrid && gridRow.childCount > 0) items.addView(gridRow)
        val footer = TextView(this).apply {
            text = "＋  New tab                         Close current tab"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setOnClickListener { dialog.dismiss(); openTab(homeUrl) }
            setOnLongClickListener { dialog.dismiss(); closeCurrentTab(); true }
        }
        root.addView(footer)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.78).toInt())
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.78).toInt())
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
        val light = isLightAppearance()
        val sheetColor = if (light) 0xFFF1F1F3.toInt() else 0xFF1F1F22.toInt()
        val cardColor = if (light) 0xFFFFFFFF.toInt() else 0xFF2D2D31.toInt()
        val mutedColor = secondaryTextColor()
        val dialog = android.app.Dialog(this)

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(20))
            background = GradientDrawable().apply {
                setColor(sheetColor)
                val radius = dp(30).toFloat()
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
        }

        val handleFrame = FrameLayout(this)
        val handle = View(this).apply {
            background = roundedBackground(if (light) 0xFFB8B8BD.toInt() else 0xFF85858A.toInt(), 20)
        }
        handleFrame.addView(handle, FrameLayout.LayoutParams(dp(52), dp(4), Gravity.CENTER))
        sheet.addView(handleFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(24)
        ))

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        scroll.addView(content, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        sheet.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        fun sectionLabel(label: String) {
            content.addView(TextView(this).apply {
                text = label.uppercase()
                textSize = 10f
                letterSpacing = 0.12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(mutedColor)
                setPadding(dp(4), dp(17), 0, dp(9))
            })
        }

        fun menuRow(
            icon: String,
            title: String,
            subtitle: String,
            trailing: String = "›",
            enabled: Boolean = true,
            action: (() -> Unit)? = null
        ) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedBackground(cardColor, 19)
                alpha = if (enabled) 1f else 0.62f
            }
            row.addView(TextView(this).apply {
                text = icon
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(primaryTextColor())
            }, LinearLayout.LayoutParams(dp(42), dp(44)))

            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(8), 0)
            }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 15f
                setTextColor(primaryTextColor())
            })
            if (subtitle.isNotBlank()) {
                labels.addView(TextView(this).apply {
                    text = subtitle
                    textSize = 12f
                    setTextColor(mutedColor)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = trailing
                textSize = if (trailing == "SOON") 9f else 21f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(if (trailing == "SOON") mutedColor else primaryTextColor())
                if (trailing == "SOON") {
                    background = roundedBackground(if (light) 0xFFE9E9EC.toInt() else 0xFF3A3A40.toInt(), 30)
                    setPadding(dp(9), dp(6), dp(9), dp(6))
                }
            })
            if (enabled && action != null) {
                row.isClickable = true
                row.setOnClickListener {
                    dialog.dismiss()
                    action.invoke()
                }
            }
            content.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(7) })
        }

        sectionLabel("Quick access")

        val privateCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            background = roundedBackground(cardColor, 22)
            setOnClickListener {
                dialog.dismiss()
                openTab(homeUrl, privateMode = true)
            }
        }
        privateCard.addView(TextView(this).apply {
            text = "◉"
            textSize = 28f
            setTextColor(accentColor())
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val privateLabels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
        }
        privateLabels.addView(TextView(this).apply {
            text = "Private browsing"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(primaryTextColor())
        })
        privateLabels.addView(TextView(this).apply {
            text = "Open a separate tab that stays out of normal history."
            textSize = 11f
            setTextColor(mutedColor)
            setPadding(0, dp(3), 0, 0)
        })
        privateCard.addView(privateLabels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        privateCard.addView(TextView(this).apply {
            text = "OPEN"
            textSize = 10f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = roundedBackground(accentColor(), 24)
            setPadding(dp(13), dp(10), dp(13), dp(10))
        })
        content.addView(privateCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        menuRow("◉", "VPN", "VPN service is not available yet", "SOON", enabled = false)
        menuRow("♧", "Extensions", "Add-on support is coming soon", "SOON", enabled = false)

        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(13), 0, dp(2))
        }
        fun shortcut(icon: String, label: String, action: (() -> Unit)?): LinearLayout {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(3), dp(9), dp(3), dp(9))
                background = roundedBackground(cardColor, 16)
                alpha = if (action == null) 0.58f else 1f
                if (action != null) {
                    setOnClickListener {
                        dialog.dismiss()
                        action.invoke()
                    }
                }
            }
            tile.addView(TextView(this).apply {
                text = icon
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(primaryTextColor())
            })
            tile.addView(TextView(this).apply {
                text = label
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(primaryTextColor())
                setPadding(0, dp(4), 0, 0)
            })
            return tile
        }
        val shortcutActions = listOf(
            shortcut("◷", "History") { showSavedItems(dataStore.history(), "History") },
            shortcut("★", "Bookmarks") { showSavedItems(dataStore.bookmarks(), "Bookmarks") },
            shortcut("↓", "Downloads") { showDownloads() },
            shortcut("⚿", "Passwords", null)
        )
        shortcutActions.forEachIndexed { index, tile ->
            shortcuts.addView(tile, LinearLayout.LayoutParams(0, dp(88), 1f).apply {
                if (index > 0) marginStart = dp(4)
                if (index < shortcutActions.lastIndex) marginEnd = dp(4)
            })
        }
        content.addView(shortcuts)

        sectionLabel("Your browser")
        menuRow("◉", "Sign in", "Account sync is coming soon", "SOON", enabled = false)
        menuRow("⌂", "Customize homepage", "Shortcuts, privacy and opening screen") {
            showHomepageSettings()
        }
        menuRow("⚙", "Settings", "Privacy, appearance and search options", "›") {
            showAppSettings()
        }
        menuRow("✦", "Customize browser", "Theme, toolbar, shortcuts and gestures") {
            showCustomizeSettings()
        }

        sectionLabel("More tools")
        menuRow("＋", "New tab", "Open a fresh browser tab") { openTab(homeUrl) }
        menuRow("▢", "Tabs", "Switch between open tabs") { showTabs() }
        menuRow("⌕", "Find in page", "Search text on the current page") { showFindInPage() }
        menuRow("▤", "Save page as PDF", "Create a PDF copy of this page") { saveCurrentPageAsPdf() }
        menuRow("▧", "Print page", "Open Android print options") { printCurrentPage() }
        menuRow("⇧", "Export encrypted backup", "Save history, bookmarks and tab links") {
            showBackupExportDialog()
        }
        menuRow("⇩", "Import encrypted backup", "Restore a BLACK CAT backup") {
            showBackupImportDialog()
        }
        menuRow("G", "Search engine", "Choose Google, DuckDuckGo or Bing") {
            showSearchSettings()
        }
        menuRow("◈", "Rendering engine", "View the installed browser engine") {
            showEngineSettings()
        }
        menuRow("⌫", "Clear browsing data", "Remove saved browser data") {
            confirmClearAllBrowsingData()
        }

        dialog.setContentView(sheet)
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        dialog.window?.let { window ->
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            val height = (resources.displayMetrics.heightPixels * 0.76f).toInt()
                .coerceAtLeast(dp(430))
                .coerceAtMost(dp(720))
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height)
            window.setGravity(Gravity.BOTTOM)
            window.navigationBarColor = sheetColor
            val attributes = window.attributes
            attributes.dimAmount = 0.58f
            window.attributes = attributes
        }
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
        ensureHomePanelAttached()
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
        settingsScreenVisible = true
        val backgroundColor = if (isLightAppearance()) 0xFFF5F4F6.toInt() else 0xFF1F1D20.toInt()
        val dividerColor = if (isLightAppearance()) 0xFFE4E1E5.toInt() else 0xFF403D42.toInt()
        val textColor = primaryTextColor()
        val secondary = secondaryTextColor()
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            contentDescription = "Back"
            setOnClickListener { closeSettingsScreen() }
        }, LinearLayout.LayoutParams(dp(52), dp(60)))
        toolbar.addView(TextView(this).apply {
            text = "Search"
            textSize = 25f
            setTextColor(textColor)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, dp(60), 1f))
        screen.addView(toolbar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(60)
        ))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(28))
        }
        scroll.addView(content, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        screen.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        fun section(title: String) {
            content.addView(TextView(this).apply {
                text = title
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(textColor)
                setPadding(dp(16), dp(22), dp(8), dp(12))
            })
        }

        fun row(
            title: String,
            summary: String = "",
            action: (() -> Unit)? = null,
            comingSoon: Boolean = false
        ) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(13))
                isClickable = action != null
                isFocusable = action != null
                alpha = if (comingSoon) 0.66f else 1f
                if (action != null) setOnClickListener { action.invoke() }
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = title
                textSize = 16f
                setTextColor(textColor)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (comingSoon) top.addView(TextView(this).apply {
                text = "COMING SOON"
                textSize = 9f
                setTextColor(secondary)
                background = roundedBackground(dividerColor, 16)
                setPadding(dp(8), dp(5), dp(8), dp(5))
            }) else if (action != null) top.addView(TextView(this).apply {
                text = "›"
                textSize = 22f
                setTextColor(textColor)
            })
            item.addView(top)
            if (summary.isNotBlank()) item.addView(TextView(this).apply {
                text = summary
                textSize = 13f
                setTextColor(secondary)
                setPadding(0, dp(3), 0, 0)
            })
            content.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            content.addView(View(this).apply { setBackgroundColor(dividerColor) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(16)
                })
        }

        fun toggle(
            title: String,
            summary: String,
            key: String,
            defaultValue: Boolean = true,
            enabled: Boolean = true
        ) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(10), dp(12))
                alpha = if (enabled) 1f else 0.58f
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 16f
                setTextColor(textColor)
            })
            if (summary.isNotBlank()) labels.addView(TextView(this).apply {
                text = summary
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp(3), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val control = Switch(this).apply {
                isChecked = settings.getBoolean(key, defaultValue)
                isEnabled = enabled
                thumbTintList = android.content.res.ColorStateList.valueOf(if (isChecked) accentColor() else secondary)
                setOnCheckedChangeListener { _, checked ->
                    settings.edit().putBoolean(key, checked).apply()
                }
            }
            item.addView(control)
            if (enabled) item.setOnClickListener { control.isChecked = !control.isChecked }
            content.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            content.addView(View(this).apply { setBackgroundColor(dividerColor) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(16)
                })
        }

        fun openDefaultEnginePicker() {
            val enabledIds = enabledSearchEngineIds() + searchRegistry.activeProviderId
            val providers = searchRegistry.available().filter { it.id in enabledIds }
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
                    showSearchSettings()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        fun manageEngines() {
            val providers = searchRegistry.available()
            val enabled = (enabledSearchEngineIds() + searchRegistry.activeProviderId).toMutableSet()
            val names = providers.map { it.displayName }.toTypedArray()
            val checked = providers.map { it.id in enabled }.toBooleanArray()
            android.app.AlertDialog.Builder(this)
                .setTitle("Manage alternative search engines")
                .setMessage("Choose which engines appear in the default search engine selector. The active engine remains enabled.")
                .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                    val id = providers[which].id
                    if (id == searchRegistry.activeProviderId && !isChecked) {
                        Toast.makeText(this, "Choose another default before disabling this engine.", Toast.LENGTH_SHORT).show()
                    } else if (isChecked) enabled.add(id) else enabled.remove(id)
                }
                .setPositiveButton("Save") { _, _ ->
                    enabled.add(searchRegistry.activeProviderId)
                    settings.edit().putStringSet("enabled_search_engines", enabled.toSet()).apply()
                    showSearchSettings()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        section("Search engines")
        row("Default search engine", searchRegistry.active().displayName, action = { openDefaultEnginePicker() })
        row("Manage alternative search engines", "${searchRegistry.available().size} search engines available", action = { manageEngines() })
        toggle("Enable Google Lens search", "Image search is not implemented in this build.", "google_lens_search", false, false)
        row("Add search widget to Home screen", "Home-screen widgets are not available yet", comingSoon = true)

        section("Suggestions from search engines")
        toggle("Show search suggestions", "Live suggestions while typing (Google, Bing and DuckDuckGo).", "show_search_suggestions", true)
        toggle("Show in private sessions", "Off by default; enable to request remote suggestions in private tabs.", "suggestions_in_private", false)
        toggle("Show trending suggestions", "Trending query feeds are not available yet.", "show_trending_suggestions", false, false)
        toggle("Show recent searches", "Keep up to 20 recent searches on this device.", "show_recent_searches", true)

        section("Address bar - BLACK CAT Suggest")
        toggle("Search browsing history", "Include matching history addresses while typing.", "search_history", true)
        toggle("Search bookmarks", "Include matching saved bookmarks while typing.", "search_bookmarks", true)
        toggle("Search synced tabs", "Account sync is not available yet.", "search_synced_tabs", false, false)
        toggle("Suggestions from BLACK CAT", "Use supported search-engine suggestion providers.", "show_search_suggestions", true)
        toggle("Suggestions from sponsors", "BLACK CAT does not show sponsored search suggestions.", "sponsored_suggestions", false, false)

        section("Address bar preferences")
        toggle("Show clipboard suggestions", "Clipboard suggestions are not implemented.", "clipboard_suggestions", false, false)
        toggle("Show voice search", "Voice search is not implemented.", "voice_search", false, false)
        toggle("Autocomplete URLs", "Allow saved addresses in address-bar suggestions.", "autocomplete_urls", true)

        setContentView(screen)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
    }

    private fun enabledSearchEngineIds(): Set<String> {
        val defaults = searchRegistry.available().map { it.id }.toSet()
        return (settings.getStringSet("enabled_search_engines", null)?.toSet() ?: defaults).intersect(defaults)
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
        ensureHomePanelAttached()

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
        if (settingsScreenVisible) {
            closeSettingsScreen()
            return
        }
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
        registerShakeDetection()
        activeTab()?.session?.setActive(true)
        val openingScreen = settings.getString("homepage_opening_screen", "last_tab")
        val backgroundedAt = settings.getLong("last_backgrounded_at", 0L)
        val inactiveForFourHours = backgroundedAt > 0L &&
            System.currentTimeMillis() - backgroundedAt >= 4L * 60L * 60L * 1000L
        if (openingScreen == "homepage_after_four_hours" && inactiveForFourHours) {
            settings.edit().putLong("last_backgrounded_at", 0L).apply()
            window.decorView.post { if (!isFinishing && !isDestroyed) openTab(homeUrl) }
        }
    }

    override fun onStop() {
        unregisterShakeDetection()
        settings.edit().putLong("last_backgrounded_at", System.currentTimeMillis()).apply()
        persistOpenTabs()
        tabs.forEach { it.session.setActive(false) }
        super.onStop()
    }

    override fun onDestroy() {
        suggestionHandler.removeCallbacksAndMessages(null)
        suggestionExecutor.shutdownNow()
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
        private const val REQUEST_DEFAULT_BROWSER = 7417
        private const val TAG = "BlackCatBrowser"
        private const val MAX_QUEUED_DOWNLOADS = 5
        private const val MAX_OPEN_TABS = 20
        private const val MAX_BACKUP_FILE_BYTES = 6 * 1024 * 1024
    }
}
