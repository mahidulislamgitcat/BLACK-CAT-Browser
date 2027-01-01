package app.blackcat.browser

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.blackcat.browser.data.BookmarkEntry
import app.blackcat.browser.data.BookmarkFolder
import app.blackcat.browser.data.BrowserDataStore
import app.blackcat.browser.data.ImportedBookmark
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Full-screen bookmark library. All bookmark metadata stays in the browser's local profile.
 * Import/export uses the interoperable Netscape bookmark HTML format.
 */
class BookmarkManager(
    private val activity: ComponentActivity,
    private val dataStore: BrowserDataStore,
    private val onOpenUrl: (String) -> Unit
) {
    private val preferences = activity.getSharedPreferences("blackcat_settings", Context.MODE_PRIVATE)
    // Read theme values on demand so a settings change is reflected on the next render.
    private val lightTheme: Boolean get() = preferences.getString("theme_mode", "dark") == "light"
    private val backgroundColor: Int get() = if (lightTheme) 0xFFF3F7F8.toInt() else 0xFF202535.toInt()
    private val surfaceColor: Int get() = if (lightTheme) Color.WHITE else 0xFF292D3D.toInt()
    private val raisedColor: Int get() = if (lightTheme) 0xFFE4EEF1.toInt() else 0xFF34394B.toInt()
    private val primaryColor: Int get() = if (lightTheme) 0xFF19252D.toInt() else 0xFFF7F8FC.toInt()
    private val secondaryColor: Int get() = if (lightTheme) 0xFF657581.toInt() else 0xFFADB6C7.toInt()
    private val accentColor: Int get() = if (lightTheme) 0xFF287E8D.toInt() else 0xFF65B6C2.toInt()
    private val faviconCache = object : LruCache<String, Bitmap>(4 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = maxOf(1, value.byteCount / 1024)
    }

    private var dialog: Dialog? = null
    private var currentFolderId: String? = null
    private var searchQuery = ""
    private var searchVisible = false
    private var selectionMode = false
    private val selectedIds = linkedSetOf<String>()
    private var pendingExport = ""

    private val importLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) importHtml(uri) }

    private val exportLauncher = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/html")
    ) { uri ->
        if (uri != null) writeExport(uri, pendingExport)
        else pendingExport = ""
    }

    fun show() {
        currentFolderId = null
        searchQuery = ""
        searchVisible = false
        selectionMode = false
        selectedIds.clear()
        if (dialog == null) {
            dialog = Dialog(activity).apply {
                setOnDismissListener {
                    selectionMode = false
                    selectedIds.clear()
                }
            }
        }
        render()
        dialog?.show()
        dialog?.window?.apply {
            setBackgroundDrawable(ColorDrawable(backgroundColor))
            setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun label(
        value: String,
        size: Float = 14f,
        color: Int = primaryColor,
        bold: Boolean = false
    ): TextView = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun iconButton(symbol: String, description: String, action: () -> Unit): TextView =
        label(symbol, 25f).apply {
            gravity = Gravity.CENTER
            contentDescription = description
            isClickable = true
            isFocusable = true
            background = rounded(raisedColor, 14)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { action() }
        }

    private fun render() {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
            setPadding(dp(14), dp(8), dp(14), dp(14))
        }

        val toolbar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolbar.addView(iconButton(if (currentFolderId == null) "×" else "‹", "Back") {
            if (currentFolderId == null) dialog?.dismiss()
            else {
                currentFolderId = dataStore.bookmarkFolders().firstOrNull { it.id == currentFolderId }?.parentId
                selectedIds.clear()
                render()
            }
        }, LinearLayout.LayoutParams(dp(46), dp(46)))

        val titleBlock = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        val currentFolder = dataStore.bookmarkFolders().firstOrNull { it.id == currentFolderId }
        titleBlock.addView(label(
            if (selectionMode) "${selectedIds.size} selected" else currentFolder?.name ?: "Bookmarks",
            20f, primaryColor, true
        ))
        titleBlock.addView(label(
            if (selectionMode) "Choose bookmarks to manage" else "Saved pages and folders",
            11f, secondaryColor
        ))
        toolbar.addView(titleBlock, LinearLayout.LayoutParams(0, dp(48), 1f))

        if (selectionMode) {
            toolbar.addView(iconButton("↪", "Move selected") { moveSelectedBookmarks() },
                LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(5) })
            toolbar.addView(iconButton("⌫", "Delete selected") { deleteSelectedBookmarks() },
                LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(5) })
            toolbar.addView(iconButton("✓", "Finish selecting") {
                selectionMode = false
                selectedIds.clear()
                render()
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(5) })
        } else {
            toolbar.addView(iconButton("⌕", "Search bookmarks") {
                searchVisible = !searchVisible
                if (!searchVisible) searchQuery = ""
                render()
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(5) })
            toolbar.addView(iconButton("＋", "Add folder") { showAddFolderDialog() },
                LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(5) })
            val more = iconButton("⋮", "More bookmark options") { }
            more.setOnClickListener { showOptionsMenu(more) }
            toolbar.addView(more, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(5) })
        }
        root.addView(toolbar)

        if (searchVisible && !selectionMode) {
            val search = EditText(activity).apply {
                setSingleLine(true)
                hint = "Search bookmarks"
                textSize = 14f
                setTextColor(primaryColor)
                setHintTextColor(secondaryColor)
                background = rounded(surfaceColor, 15)
                setPadding(dp(14), 0, dp(14), 0)
                setText(searchQuery)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        searchQuery = s?.toString().orEmpty()
                        renderListOnly(root)
                    }
                    override fun afterTextChanged(s: Editable?) = Unit
                })
            }
            root.addView(search, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply { topMargin = dp(10) })
        }

        val summary = label(
            summaryText(), 11f, secondaryColor
        ).apply { setPadding(dp(4), dp(10), dp(4), dp(8)) }
        root.addView(summary)

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val listContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3), 0, dp(20))
        }
        scroll.addView(listContainer, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        populateList(listContainer)

        dialog?.setContentView(root)
        dialog?.window?.apply {
            setBackgroundDrawable(ColorDrawable(backgroundColor))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    private fun renderListOnly(root: LinearLayout) {
        // Rebuild the content list while keeping the search field and keyboard state intact.
        val scroll = root.getChildAt(root.childCount - 1) as? ScrollView ?: return
        val list = scroll.getChildAt(0) as? LinearLayout ?: return
        populateList(list)
    }

    private fun summaryText(): String {
        val entries = visibleBookmarks()
        val allFolders = dataStore.bookmarkFolders()
        val folders = if (currentFolderId == null) allFolders.size
            else descendantsOf(currentFolderId!!, allFolders).size
        return "${entries.size} bookmarks  ·  $folders folders"
    }

    private fun visibleBookmarks(): List<BookmarkEntry> {
        val query = searchQuery.trim()
        val folders = dataStore.bookmarkFolders()
        val scopedFolderIds = mutableSetOf<String?>()
        if (query.isBlank()) {
            scopedFolderIds.add(currentFolderId)
        } else if (currentFolderId == null) {
            // Searching from the root includes every nested folder.
            scopedFolderIds.add(null)
            folders.forEach { scopedFolderIds.add(it.id) }
        } else {
            scopedFolderIds.add(currentFolderId)
            scopedFolderIds.addAll(descendantsOf(currentFolderId!!, folders))
        }

        return dataStore.bookmarkEntries()
            .filter { it.folderId in scopedFolderIds }
            .filter {
                query.isBlank() || it.title.contains(query, true) ||
                    it.url.contains(query, true) ||
                    it.folderId?.let(::folderPath)?.contains(query, true) == true
            }
            .let { entries ->
                when (preferences.getString("bookmarks_sort", "date")) {
                    "title" -> entries.sortedBy { it.title.lowercase(Locale.ROOT) }
                    "website" -> entries.sortedBy {
                        runCatching { Uri.parse(it.url).host.orEmpty() }.getOrDefault("")
                    }
                    else -> entries.sortedByDescending { it.createdAt }
                }
            }
    }

    private fun populateList(container: LinearLayout) {
        container.removeAllViews()
        val folders = dataStore.bookmarkFolders()
            .filter { it.parentId == currentFolderId }
            .sortedBy { it.name.lowercase(Locale.ROOT) }

        if (folders.isNotEmpty()) {
            container.addView(label("FOLDERS", 10f, secondaryColor, true).apply {
                setPadding(dp(5), dp(10), 0, dp(7))
            })
            folders.forEach { folder -> container.addView(folderRow(folder)) }
        }

        val bookmarks = visibleBookmarks()
        if (bookmarks.isNotEmpty()) {
            container.addView(label("BOOKMARKS", 10f, secondaryColor, true).apply {
                setPadding(dp(5), dp(16), 0, dp(7))
            })
            val viewMode = preferences.getString("bookmarks_view", "icons")
            val thumbnailSize = preferences.getString("bookmarks_thumbnail_size", "medium")
            val iconColumns = when (thumbnailSize) {
                "small" -> 4
                "large" -> 2
                else -> 3
            }
            val thumbnailColumns = when (thumbnailSize) {
                "small" -> 3
                "large" -> 1
                else -> 2
            }
            when (viewMode) {
                "icon_grid" -> addGrid(container, bookmarks, iconColumns, ::bookmarkCard)
                "thumbnail_grid" -> addGrid(container, bookmarks, thumbnailColumns) {
                    bookmarkCard(it, detailed = false, thumbnail = true)
                }
                "detailed_thumbnails" -> bookmarks.forEach {
                    container.addView(bookmarkCard(it, detailed = true, thumbnail = true))
                }
                "list" -> bookmarks.forEach { container.addView(bookmarkRow(it, compact = true)) }
                else -> bookmarks.forEach { container.addView(bookmarkRow(it, compact = false)) }
            }
        }

        if (folders.isEmpty() && bookmarks.isEmpty()) {
            val empty = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(64), dp(20), dp(64))
                background = rounded(surfaceColor, 22)
            }
            empty.addView(label(
                if (searchQuery.isNotBlank()) "No matching bookmarks" else "No bookmarks here yet",
                17f, primaryColor, true
            ).apply { gravity = Gravity.CENTER })
            empty.addView(label(
                if (searchQuery.isNotBlank()) "Try another title or website address." else "Add a bookmark or create a folder to get started.",
                12f, secondaryColor
            ).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
            container.addView(empty, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(28) })
        }
    }

    private fun addGrid(
        container: LinearLayout,
        entries: List<BookmarkEntry>,
        columns: Int,
        create: (BookmarkEntry) -> View
    ) {
        var index = 0
        while (index < entries.size) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            repeat(columns) { column ->
                if (index < entries.size) {
                    val item = create(entries[index++])
                    row.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (column > 0) marginStart = dp(6)
                        if (column < columns - 1) marginEnd = dp(6)
                    })
                } else {
                    row.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
                }
            }
            container.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
    }

    private fun folderRow(folder: BookmarkFolder): View {
        val allFolders = dataStore.bookmarkFolders()
        val subtreeIds = descendantsOf(folder.id, allFolders) + folder.id
        val count = dataStore.bookmarkEntries().count { it.folderId in subtreeIds }
        val childCount = subtreeIds.size - 1
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(8), dp(10))
            background = rounded(surfaceColor, 17)
            isClickable = true
            isFocusable = true
        }
        row.addView(label("▰", 28f, accentColor, true).apply {
            gravity = Gravity.CENTER
            background = rounded(raisedColor, 13)
        }, LinearLayout.LayoutParams(dp(52), dp(48)))
        val labels = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        labels.addView(label(folder.name, 15f, primaryColor, true))
        labels.addView(label("$count bookmarks  ·  $childCount folders", 11f, secondaryColor).apply {
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label("⋮", 23f, secondaryColor).apply {
            gravity = Gravity.CENTER
            setOnClickListener { showFolderActions(folder, it) }
        }, LinearLayout.LayoutParams(dp(34), dp(42)))
        row.setOnClickListener {
            if (selectionMode) return@setOnClickListener
            currentFolderId = folder.id
            searchQuery = ""
            render()
        }
        row.setOnLongClickListener {
            showFolderActions(folder, it)
            true
        }
        return row.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) }
        }
    }

    private fun bookmarkRow(entry: BookmarkEntry, compact: Boolean): View {
        val host = Uri.parse(entry.url).host?.removePrefix("www.") ?: entry.url
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(if (compact) 8 else 11), dp(6), dp(if (compact) 8 else 11))
            background = rounded(surfaceColor, 16)
            isClickable = true
            isFocusable = true
        }
        row.addView(faviconView(entry.url, if (compact) 38 else 48), LinearLayout.LayoutParams(
            dp(if (compact) 38 else 48), dp(if (compact) 38 else 48)
        ))
        val labels = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, dp(4), 0)
        }
        labels.addView(label(entry.title, 14f, primaryColor, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        labels.addView(label(host, 11f, secondaryColor).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        if (!compact) {
            labels.addView(label(entry.url, 10f, secondaryColor).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
        }
        row.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selectionMode) {
            row.addView(label(if (entry.id in selectedIds) "☑" else "○", 21f, accentColor).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(34), dp(42)))
        } else {
            row.addView(label("⋮", 22f, secondaryColor).apply {
                gravity = Gravity.CENTER
                setOnClickListener { showBookmarkActions(entry, it) }
            }, LinearLayout.LayoutParams(dp(34), dp(42)))
        }
        row.setOnClickListener { onBookmarkPressed(entry) }
        row.setOnLongClickListener {
            if (selectionMode) onBookmarkPressed(entry) else showBookmarkActions(entry, it)
            true
        }
        return row.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) }
        }
    }

    private fun bookmarkCard(
        entry: BookmarkEntry,
        detailed: Boolean = false,
        thumbnail: Boolean = false
    ): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(9))
            background = rounded(surfaceColor, 17)
            isClickable = true
            isFocusable = true
        }
        val host = Uri.parse(entry.url).host?.removePrefix("www.") ?: entry.url
        val preview = FrameLayout(activity).apply {
            background = rounded(previewColor(entry.url), 12)
            clipToOutline = true
        }
        val iconSize = if (detailed) 72 else if (thumbnail) 60 else 42
        preview.addView(faviconView(entry.url, iconSize), FrameLayout.LayoutParams(
            dp(iconSize), dp(iconSize), Gravity.CENTER
        ))
        preview.addView(label(host, 9f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(5), dp(2), dp(5), dp(2))
            setBackgroundColor(0x66000000)
        }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(20), Gravity.BOTTOM
        ))
        val previewHeight = when (preferences.getString("bookmarks_thumbnail_size", "medium")) {
            "small" -> if (detailed) 104 else if (thumbnail) 82 else 74
            "large" -> if (detailed) 170 else if (thumbnail) 152 else 74
            else -> if (detailed) 136 else if (thumbnail) 112 else 74
        }
        card.addView(preview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(previewHeight)
        ))
        card.addView(label(entry.title, 13f, primaryColor, true).apply {
            maxLines = if (detailed) 2 else 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(3), dp(7), dp(2), 0)
        })
        card.addView(label(host, 10f, secondaryColor).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(3), dp(3), dp(2), 0)
        })
        if (detailed) {
            card.addView(label("Added ${android.text.format.DateFormat.getDateFormat(activity).format(java.util.Date(entry.createdAt))}",
                10f, secondaryColor).apply { setPadding(dp(3), dp(5), dp(2), 0) })
        }
        if (selectionMode) {
            card.addView(label(if (entry.id in selectedIds) "☑ Selected" else "○ Select",
                11f, accentColor, true).apply { setPadding(dp(3), dp(7), 0, 0) })
        }
        card.setOnClickListener { onBookmarkPressed(entry) }
        card.setOnLongClickListener {
            if (selectionMode) onBookmarkPressed(entry) else showBookmarkActions(entry, it)
            true
        }
        return card
    }

    private fun faviconView(url: String, size: Int): View {
        val uri = Uri.parse(url)
        val host = uri.host.orEmpty()
        val cacheKey = "${uri.scheme}://${host}:${uri.port}"
        val frame = FrameLayout(activity).apply {
            background = rounded(previewColor(url), 13)
            clipToOutline = true
        }
        val fallback = label(siteInitial(host), 19f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
        }
        frame.addView(fallback, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        val image = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(size / 6), dp(size / 6), dp(size / 6), dp(size / 6))
            contentDescription = "Website icon for $host"
            tag = cacheKey
        }
        frame.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val cached = faviconCache.get(cacheKey)
        if (cached != null) {
            image.setImageBitmap(cached)
            fallback.visibility = View.GONE
        } else if (host.isNotBlank() && faviconRequests.add(cacheKey)) {
            faviconExecutor.execute {
                val bitmap = fetchFavicon(uri)
                if (bitmap != null) faviconCache.put(cacheKey, bitmap)
                faviconRequests.remove(cacheKey)
                if (bitmap != null) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed && image.tag == cacheKey) {
                            image.setImageBitmap(bitmap)
                            fallback.visibility = View.GONE
                        }
                    }
                }
            }
        }
        return frame
    }

    /** Fetch conventional favicon paths from the bookmarked site's own origin only. */
    private fun fetchFavicon(pageUri: Uri): Bitmap? {
        val candidates = listOf("/favicon.ico", "/favicon.png", "/apple-touch-icon.png")
        for (path in candidates) {
            val iconUri = pageUri.buildUpon()
                .encodedPath(path)
                .clearQuery()
                .fragment(null)
                .build()
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(iconUri.toString()).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 3500
                    readTimeout = 3500
                    // Do not follow a favicon redirect to an unrelated/private host.
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "BLACK-CAT-Browser/1.5")
                    setRequestProperty("Accept", "image/*")
                }
                if (connection.responseCode !in 200..299) continue
                if (connection.contentLengthLong > MAX_FAVICON_BYTES) continue
                val bytes = connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > MAX_FAVICON_BYTES) return null
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                // Decode at a bounded size; a tiny compressed image can otherwise
                // expand into a very large bitmap and exhaust the browser process.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
                var sampleSize = 1
                while (bounds.outWidth / sampleSize > 256 || bounds.outHeight / sampleSize > 256) {
                    sampleSize *= 2
                }
                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)?.let { return it }
            } catch (_: Exception) {
                // Try another common icon path if this site does not expose one.
            } finally {
                connection?.disconnect()
            }
        }
        return null
    }

    private fun siteInitial(value: String): String =
        value.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "•"

    private fun previewColor(url: String): Int {
        val palette = intArrayOf(
            0xFF277C92.toInt(), 0xFF4D6C9A.toInt(), 0xFF74619B.toInt(),
            0xFF397E70.toInt(), 0xFF9A684C.toInt(), 0xFF596A7B.toInt()
        )
        return palette[(url.hashCode() and Int.MAX_VALUE) % palette.size]
    }

    private fun onBookmarkPressed(entry: BookmarkEntry) {
        if (selectionMode) {
            if (!selectedIds.add(entry.id)) selectedIds.remove(entry.id)
            render()
        } else {
            dialog?.dismiss()
            onOpenUrl(entry.url)
        }
    }

    private fun showOptionsMenu(anchor: View) {
        val popup = PopupMenu(activity, anchor)
        popup.menu.add(0, 1, 0, "Add bookmark")
        popup.menu.add(0, 2, 1, "New folder")
        popup.menu.add(0, 3, 2, "Import bookmarks")
        popup.menu.add(0, 4, 3, "Export bookmarks")
        popup.menu.add(0, 5, 4, "Sort by")
        popup.menu.add(0, 6, 5, "View as")
        popup.menu.add(0, 8, 6, "Thumbnail size")
        popup.menu.add(0, 7, 7, if (selectionMode) "Stop selecting" else "Select")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showAddBookmarkDialog()
                2 -> showAddFolderDialog()
                3 -> importLauncher.launch(arrayOf("text/html", "application/x-netscape-bookmarks", "text/plain"))
                4 -> {
                    pendingExport = exportHtml()
                    exportLauncher.launch("BLACK-CAT-bookmarks.html")
                }
                5 -> showSortChoices()
                6 -> showViewChoices()
                8 -> showThumbnailSizeChoices()
                7 -> {
                    selectionMode = !selectionMode
                    selectedIds.clear()
                    render()
                }
            }
            true
        }
        popup.show()
    }

    private fun showSortChoices() {
        val options = arrayOf("Date added", "Title (A–Z)", "Website (A–Z)")
        val keys = arrayOf("date", "title", "website")
        val selected = keys.indexOf(preferences.getString("bookmarks_sort", "date")).coerceAtLeast(0)
        android.app.AlertDialog.Builder(activity)
            .setTitle("Sort bookmarks by")
            .setSingleChoiceItems(options, selected) { picker, which ->
                preferences.edit().putString("bookmarks_sort", keys[which]).apply()
                picker.dismiss()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showViewChoices() {
        val options = arrayOf(
            "List", "Icons list", "Icon grid", "Thumbnail grid", "Detailed thumbnails"
        )
        val keys = arrayOf("list", "icons", "icon_grid", "thumbnail_grid", "detailed_thumbnails")
        val selected = keys.indexOf(preferences.getString("bookmarks_view", "icons")).coerceAtLeast(0)
        android.app.AlertDialog.Builder(activity)
            .setTitle("View as")
            .setSingleChoiceItems(options, selected) { picker, which ->
                preferences.edit().putString("bookmarks_view", keys[which]).apply()
                picker.dismiss()
                render()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showThumbnailSizeChoices() {
        val options = arrayOf("Small", "Medium", "Large")
        val keys = arrayOf("small", "medium", "large")
        val selected = keys.indexOf(
            preferences.getString("bookmarks_thumbnail_size", "medium")
        ).coerceAtLeast(0)
        android.app.AlertDialog.Builder(activity)
            .setTitle("Thumbnail size")
            .setSingleChoiceItems(options, selected) { picker, which ->
                preferences.edit().putString("bookmarks_thumbnail_size", keys[which]).apply()
                picker.dismiss()
                render()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAddBookmarkDialog() {
        val fields = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
        }
        val titleInput = EditText(activity).apply {
            hint = "Bookmark title"
            setSingleLine(true)
            setTextColor(primaryColor)
        }
        val urlInput = EditText(activity).apply {
            hint = "https://example.com"
            setSingleLine(true)
            setTextColor(primaryColor)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        fields.addView(titleInput)
        fields.addView(urlInput)
        android.app.AlertDialog.Builder(activity)
            .setTitle("Add bookmark")
            .setView(fields)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create().also { alert ->
                alert.setOnShowListener {
                    alert.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val url = urlInput.text.toString().trim()
                        val title = titleInput.text.toString().trim()
                        val added = dataStore.addBookmark(url, title.ifBlank { null }, currentFolderId)
                        when {
                            added -> {
                                Toast.makeText(activity, "Bookmark added", Toast.LENGTH_SHORT).show()
                                alert.dismiss()
                                render()
                            }
                            !dataStore.isValidBookmarkUrl(url) -> {
                                Toast.makeText(activity, "Enter a valid website address (HTTP or HTTPS).", Toast.LENGTH_LONG).show()
                            }
                            dataStore.bookmarkEntries().any { it.url == url } -> {
                                Toast.makeText(activity, "This page is already bookmarked.", Toast.LENGTH_SHORT).show()
                            }
                            else -> Toast.makeText(activity, "Bookmark could not be saved. Please try again.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                alert.show()
            }
    }

    private fun showAddFolderDialog() {
        val input = EditText(activity).apply {
            hint = "Folder name"
            setSingleLine(true)
            setTextColor(primaryColor)
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle("New folder")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val folder = dataStore.addBookmarkFolder(input.text.toString(), currentFolderId)
                if (folder == null) {
                    Toast.makeText(activity, "Enter a unique folder name.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "Folder created", Toast.LENGTH_SHORT).show()
                    render()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBookmarkActions(entry: BookmarkEntry, anchor: View) {
        val popup = PopupMenu(activity, anchor)
        popup.menu.add(0, 1, 0, "Open")
        popup.menu.add(0, 2, 1, "Rename")
        popup.menu.add(0, 3, 2, "Move to folder")
        popup.menu.add(0, 4, 3, "Delete")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    dialog?.dismiss()
                    onOpenUrl(entry.url)
                }
                2 -> showRenameBookmark(entry)
                3 -> showMoveBookmark(entry)
                4 -> confirmDeleteBookmark(entry)
            }
            true
        }
        popup.show()
    }

    private fun showFolderActions(folder: BookmarkFolder, anchor: View) {
        val popup = PopupMenu(activity, anchor)
        popup.menu.add(0, 1, 0, "Open")
        popup.menu.add(0, 2, 1, "Rename")
        popup.menu.add(0, 3, 2, "Move")
        popup.menu.add(0, 4, 3, "Delete")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { currentFolderId = folder.id; render() }
                2 -> showRenameFolder(folder)
                3 -> showMoveFolder(folder)
                4 -> confirmDeleteFolder(folder)
            }
            true
        }
        popup.show()
    }

    private fun showRenameBookmark(entry: BookmarkEntry) {
        val input = EditText(activity).apply {
            setSingleLine(true)
            setText(entry.title)
            setSelection(text.length)
            setTextColor(primaryColor)
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle("Rename bookmark")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                if (dataStore.renameBookmark(entry.id, input.text.toString())) render()
                else Toast.makeText(activity, "Bookmark title cannot be empty.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameFolder(folder: BookmarkFolder) {
        val input = EditText(activity).apply {
            setSingleLine(true)
            setText(folder.name)
            setSelection(text.length)
            setTextColor(primaryColor)
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle("Rename folder")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                if (dataStore.renameBookmarkFolder(folder.id, input.text.toString())) render()
                else Toast.makeText(activity, "Folder name must be unique and not empty.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoveBookmark(entry: BookmarkEntry) {
        val folders = dataStore.bookmarkFolders()
        val options = listOf("Not in a folder") + folders.map { folderPath(it.id) }
        android.app.AlertDialog.Builder(activity)
            .setTitle("Move bookmark to")
            .setItems(options.toTypedArray()) { _, which ->
                val destination = if (which == 0) null else folders[which - 1].id
                if (dataStore.moveBookmark(entry.id, destination)) render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoveFolder(folder: BookmarkFolder) {
        val folders = dataStore.bookmarkFolders()
        val descendants = descendantsOf(folder.id, folders)
        val destinations = listOf<BookmarkFolder?>(null) + folders.filter {
            it.id != folder.id && it.id !in descendants
        }
        val options = destinations.map { it?.let { target -> folderPath(target.id) } ?: "Bookmarks root" }
        android.app.AlertDialog.Builder(activity)
            .setTitle("Move folder to")
            .setItems(options.toTypedArray()) { _, which ->
                val destination = destinations[which]?.id
                if (dataStore.moveBookmarkFolder(folder.id, destination)) render()
                else Toast.makeText(activity, "This folder cannot be moved there.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun descendantsOf(id: String, folders: List<BookmarkFolder>): Set<String> {
        val result = mutableSetOf<String>()
        var changed = true
        while (changed) {
            changed = false
            folders.filter { it.parentId == id || (it.parentId != null && it.parentId in result) }.forEach {
                if (result.add(it.id)) changed = true
            }
        }
        return result
    }

    private fun folderPath(id: String): String {
        val byId = dataStore.bookmarkFolders().associateBy { it.id }
        val names = mutableListOf<String>()
        val visited = mutableSetOf<String>()
        var current = byId[id]
        while (current != null && visited.add(current.id)) {
            names.add(current.name)
            current = current.parentId?.let(byId::get)
        }
        return names.asReversed().joinToString(" / ")
    }

    private fun confirmDeleteBookmark(entry: BookmarkEntry) {
        android.app.AlertDialog.Builder(activity)
            .setTitle("Delete bookmark?")
            .setMessage("Remove “${entry.title}” from your bookmarks?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                dataStore.removeBookmarkById(entry.id)
                render()
            }
            .show()
    }

    private fun confirmDeleteFolder(folder: BookmarkFolder) {
        android.app.AlertDialog.Builder(activity)
            .setTitle("Delete folder?")
            .setMessage("Bookmarks and subfolders inside “${folder.name}” will be moved to its parent folder.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                dataStore.removeBookmarkFolder(folder.id)
                if (currentFolderId == folder.id) currentFolderId = folder.parentId
                render()
            }
            .show()
    }

    private fun moveSelectedBookmarks() {
        if (selectedIds.isEmpty()) return
        val folders = dataStore.bookmarkFolders()
        val options = listOf("Not in a folder") + folders.map { folderPath(it.id) }
        android.app.AlertDialog.Builder(activity)
            .setTitle("Move selected bookmarks to")
            .setItems(options.toTypedArray()) { _, which ->
                val destination = if (which == 0) null else folders[which - 1].id
                selectedIds.toList().forEach { dataStore.moveBookmark(it, destination) }
                selectedIds.clear()
                selectionMode = false
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteSelectedBookmarks() {
        if (selectedIds.isEmpty()) return
        android.app.AlertDialog.Builder(activity)
            .setTitle("Delete selected bookmarks?")
            .setMessage("Delete ${selectedIds.size} selected bookmarks?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                selectedIds.toList().forEach(dataStore::removeBookmarkById)
                selectedIds.clear()
                selectionMode = false
                render()
            }
            .show()
    }

    private fun importHtml(uri: Uri) {
        importExecutor.execute {
            try {
                val input = activity.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("The selected file could not be opened.")
                val html = input.use { stream ->
                    val output = StringBuilder()
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        val buffer = CharArray(8192)
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            if (output.length + count > MAX_IMPORT_CHARS) {
                                throw IllegalArgumentException("Bookmark file is larger than the 64 MB safety limit.")
                            }
                            output.append(buffer, 0, count)
                        }
                    }
                    output.toString()
                }
                val records = parseNetscapeBookmarks(html)
                val imported = dataStore.importBookmarks(records)
                val skipped = (records.size - imported).coerceAtLeast(0)
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    Toast.makeText(
                        activity,
                        "Imported $imported bookmarks; skipped $skipped duplicates or invalid entries.",
                        Toast.LENGTH_LONG
                    ).show()
                    render()
                }
            } catch (error: Exception) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    Toast.makeText(
                        activity,
                        "Import failed: ${error.localizedMessage ?: "Invalid bookmark file."}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun parseNetscapeBookmarks(html: String): List<ImportedBookmark> =
        BookmarkHtmlParser.parse(html)

    private fun exportHtml(): String {
        val folders = dataStore.bookmarkFolders()
        val entries = dataStore.bookmarkEntries()
        val out = StringBuilder()
        out.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        out.append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        out.append("<TITLE>BLACK CAT Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        val entriesByFolder = entries.groupBy { it.folderId }
        val foldersByParent = folders.groupBy { it.parentId }
        val exportedFolderIds = mutableSetOf<String>()
        // Iterative depth-first traversal avoids stack overflow for deeply nested folders.
        // Each frame is (parentId, folderToOpen, isCloseFrame).
        val stack = java.util.ArrayDeque<Triple<String?, BookmarkFolder?, Boolean>>()
        stack.addLast(Triple(null, null, false))
        while (stack.isNotEmpty()) {
            val (parentId, folderToOpen, isCloseFrame) = stack.removeLast()
            when {
                isCloseFrame -> out.append("</DL><p>\n")
                folderToOpen != null -> out.append(
                    "<DT><H3>${escapeHtml(folderToOpen.name)}</H3>\n<DL><p>\n"
                )
                else -> {
                    entriesByFolder[parentId].orEmpty().forEach { entry ->
                        out.append("<DT><A HREF=\"${escapeHtml(entry.url)}\">${escapeHtml(entry.title)}</A>\n")
                    }
                    foldersByParent[parentId].orEmpty().asReversed().forEach { folder ->
                        if (exportedFolderIds.add(folder.id)) {
                            stack.addLast(Triple(null, null, true))
                            stack.addLast(Triple(folder.id, null, false))
                            stack.addLast(Triple(null, folder, false))
                        }
                    }
                }
            }
        }
        out.append("</DL><p>\n")
        return out.toString()
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun writeExport(uri: Uri, html: String) {
        try {
            val stream = activity.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("The selected destination could not be opened.")
            stream.bufferedWriter(Charsets.UTF_8).use { it.write(html) }
            Toast.makeText(activity, "Bookmarks exported", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            Toast.makeText(
                activity,
                "Export failed: ${error.localizedMessage ?: "Unable to save file."}",
                Toast.LENGTH_LONG
            ).show()
        } finally {
            pendingExport = ""
        }
    }

    companion object {
        private const val MAX_IMPORT_CHARS = 64 * 1024 * 1024
        private const val MAX_FAVICON_BYTES = 512 * 1024
        private val faviconExecutor = Executors.newFixedThreadPool(3)
        private val importExecutor = Executors.newSingleThreadExecutor()
        private val faviconRequests = ConcurrentHashMap.newKeySet<String>()
    }
}
