package com.sharenote.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var palette: ThemePalette
    private lateinit var rootView: FrameLayout
    private lateinit var connectivityManager: ConnectivityManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (currentWorkspaceId.isNotEmpty()) {
                refreshNotes(silent = true)
                mainHandler.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            mainHandler.post {
                if (currentWorkspaceId.isNotEmpty()) {
                    refreshNotes(silent = false)
                }
            }
        }

        override fun onLost(network: Network) {
            mainHandler.post {
                updateSyncIndicator(isSyncing = false, hasError = false)
            }
        }
    }

    private var currentWorkspaceId: String = ""
    private var remoteNotes: List<NoteItem> = emptyList()
    private var displayNotes: List<NoteItem> = emptyList()
    private val expandedNoteIds = HashSet<String>()
    private var armedDeleteId: String? = null
    private var editingNoteId: String? = null
    private var callbackRegistered = false

    private var syncStatusView: TextView? = null
    private var themeChipView: Button? = null
    private var addNoteHeaderBtn: Button? = null
    private var countView: TextView? = null
    private var errorView: TextView? = null
    private var emptyView: TextView? = null
    private var notesAdapter: NotesAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = ThemeEngine.resolve(this)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        rootView = FrameLayout(this).apply {
            setBackgroundColor(palette.bg)
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.ime()
                    )
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(
                        insets.systemWindowInsetLeft,
                        insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight,
                        insets.systemWindowInsetBottom
                    )
                }
                insets
            }
        }
        setContentView(rootView)
        configureSystemBars()

        currentWorkspaceId = WorkspaceConfig.get(this)
        if (currentWorkspaceId.isNotEmpty()) {
            remoteNotes = WorkspaceConfig.loadCachedNotes(this, currentWorkspaceId)
        }
        renderCurrentScreen()
    }

    override fun onResume() {
        super.onResume()
        registerNetworkObserver()
        if (currentWorkspaceId.isNotEmpty()) {
            rebuildDisplayNotes()
            refreshNotes(silent = false)
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(pollRunnable)
        unregisterNetworkObserver()
        super.onPause()
    }

    private fun registerNetworkObserver() {
        if (callbackRegistered) return
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
            callbackRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkObserver() {
        if (!callbackRegistered) return
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
        callbackRegistered = false
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars() {
        window.statusBarColor = palette.bg
        window.navigationBarColor = palette.bg
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            val appearance = if (palette.isDark) {
                0
            } else {
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            }
            window.insetsController?.setSystemBarsAppearance(
                appearance,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            if (!palette.isDark) {
                flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            }
            window.decorView.systemUiVisibility = flags
        }
    }

    private fun applySelectedTheme(mode: ThemeMode) {
        ThemeEngine.setMode(this, mode)
        palette = ThemeEngine.resolve(this)
        rootView.setBackgroundColor(palette.bg)
        configureSystemBars()
        renderCurrentScreen()
    }

    private fun showThemeDialog() {
        val modes = ThemeMode.entries.toTypedArray()
        val labels = modes.map {
            when (it) {
                ThemeMode.SYSTEM -> "System (Material You)"
                ThemeMode.AMOLED -> "AMOLED Black"
                ThemeMode.DARK -> "Dark"
                ThemeMode.LIGHT -> "Light"
            }
        }.toTypedArray()
        val currentIdx = modes.indexOf(ThemeEngine.getMode(this)).coerceAtLeast(0)

        val dialogTheme = if (palette.isDark) {
            android.R.style.Theme_DeviceDefault_Dialog_Alert
        } else {
            android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        }

        AlertDialog.Builder(this, dialogTheme)
            .setTitle("Theme")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                dialog.dismiss()
                applySelectedTheme(modes[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderCurrentScreen() {
        rootView.removeAllViews()
        if (currentWorkspaceId.isEmpty()) {
            mainHandler.removeCallbacks(pollRunnable)
            rootView.addView(buildGateView())
        } else {
            rootView.addView(buildFeedView())
            rebuildDisplayNotes()
            refreshNotes(silent = false)
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
        }
    }

    private fun buildGateView(): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(palette.surface, palette.border, dp(18), dp(1))
            setPadding(dp(22), dp(24), dp(22), dp(22))
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            text = "Sharetxt"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.text)
        }

        val titleSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        val gateThemeBtn = smallActionBtn(
            "Theme: ${ThemeEngine.getMode(this).label}",
            palette.surfaceAlt,
            palette.text
        ) {
            showThemeDialog()
        }

        titleRow.addView(title)
        titleRow.addView(titleSpacer)
        titleRow.addView(gateThemeBtn)

        val subtitle = TextView(this).apply {
            text = "Enter your access code once. Saved on this phone until you tap Lock."
            textSize = 13.5f
            setTextColor(palette.muted)
            setPadding(0, dp(8), 0, dp(16))
        }

        val codeInput = EditText(this).apply {
            hint = "Access code"
            setHintTextColor(palette.muted)
            setTextColor(palette.text)
            textSize = 15f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = roundedBox(palette.bg, palette.border, dp(12), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val errorLabel = TextView(this).apply {
            textSize = 12.5f
            setTextColor(palette.danger)
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }

        var visible = false
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, 0)
        }

        val showBtn = pillButton("Show", palette.surfaceAlt, palette.text, palette.border) { btn ->
            visible = !visible
            codeInput.inputType = if (visible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            codeInput.setSelection(codeInput.text.length)
            btn.text = if (visible) "Hide" else "Show"
        }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        val openBtn = pillButton("Open", palette.accent, palette.onAccent, Color.TRANSPARENT) {
            val entered = codeInput.text.toString().trim()
            when {
                entered.isEmpty() -> {
                    errorLabel.text = "Enter your access code"
                    errorLabel.visibility = View.VISIBLE
                }
                entered.contains("/") -> {
                    errorLabel.text = "Code cannot contain '/'"
                    errorLabel.visibility = View.VISIBLE
                }
                else -> {
                    hideKeyboard(codeInput)
                    WorkspaceConfig.set(this, entered)
                    currentWorkspaceId = entered
                    remoteNotes = WorkspaceConfig.loadCachedNotes(this, entered)
                    renderCurrentScreen()
                }
            }
        }

        actionRow.addView(showBtn)
        actionRow.addView(spacer)
        actionRow.addView(openBtn)

        card.addView(titleRow)
        card.addView(subtitle)
        card.addView(codeInput)
        card.addView(errorLabel)
        card.addView(actionRow)
        wrapper.addView(
            card,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return wrapper
    }

    private fun buildFeedView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val title = TextView(this).apply {
            text = "Sharetxt"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.text)
        }

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, 0)
        }

        val syncText = TextView(this).apply {
            text = "Checking..."
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.muted)
        }
        syncStatusView = syncText

        val themeBtn = smallActionBtn(
            ThemeEngine.getMode(this).label,
            palette.surfaceAlt,
            palette.muted
        ) {
            showThemeDialog()
        }.apply {
            textSize = 10.5f
            setPadding(dp(7), dp(2), dp(7), dp(2))
        }
        themeChipView = themeBtn

        statusRow.addView(syncText)
        statusRow.addView(space(dp(6)))
        statusRow.addView(themeBtn)

        titleCol.addView(title)
        titleCol.addView(statusRow)

        val topSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        val listView = ListView(this).apply {
            setDivider(null)
            dividerHeight = dp(10)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(24))
        }

        val headerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 0, 0, dp(10))
        }

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(palette.surface, palette.border, dp(16), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val titleInput = EditText(this).apply {
            hint = "Title (optional)"
            setHintTextColor(palette.muted)
            setTextColor(palette.text)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            isSingleLine = true
            background = null
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }

        val composerDivider = View(this).apply {
            setBackgroundColor(palette.border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1
            )
        }

        val noteInput = EditText(this).apply {
            hint = "Type or paste a note or link..."
            setHintTextColor(palette.muted)
            setTextColor(palette.text)
            textSize = 14.5f
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            background = null
            setPadding(dp(4), dp(8), dp(4), dp(8))
            attachNumberedListWatcher(this)
        }

        val composerFoot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }

        val countLabel = TextView(this).apply {
            text = "0 notes"
            textSize = 12f
            setTextColor(palette.muted)
        }
        countView = countLabel

        val footSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        val saveBtn = pillButton("Save", palette.accent, palette.onAccent, Color.TRANSPARENT) { btn ->
            val noteTitle = titleInput.text.toString().trim()
            val noteBody = noteInput.text.toString().trim()
            if (noteTitle.isEmpty() && noteBody.isEmpty()) return@pillButton

            btn.isEnabled = false
            btn.text = "Saving..."
            hideKeyboard(noteInput)
            NoteRepository.addNoteAsync(
                context = this,
                workspaceId = currentWorkspaceId,
                title = noteTitle,
                text = noteBody,
                onQueuedOffline = {
                    titleInput.setText("")
                    noteInput.setText("")
                    btn.isEnabled = true
                    btn.text = "Save"
                    rebuildDisplayNotes()
                    updateSyncIndicator(isSyncing = false, hasError = false)
                    Toast.makeText(this, "Saved offline · Will sync online", Toast.LENGTH_SHORT).show()
                },
                onSynced = {
                    titleInput.setText("")
                    noteInput.setText("")
                    btn.isEnabled = true
                    btn.text = "Save"
                    refreshNotes(silent = true)
                }
            )
        }

        composerFoot.addView(countLabel)
        composerFoot.addView(footSpacer)
        composerFoot.addView(saveBtn)

        composer.addView(titleInput)
        composer.addView(composerDivider)
        composer.addView(noteInput)
        composer.addView(composerFoot)

        val errBanner = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.danger)
            background = roundedBox(palette.dangerBg, Color.TRANSPARENT, dp(10), 0)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        errorView = errBanner

        val empty = TextView(this).apply {
            text = "No notes yet.\nShare text or a link from any app, or save one above."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(palette.muted)
            background = roundedBox(palette.surface, palette.border, dp(14), dp(1))
            setPadding(dp(20), dp(28), dp(20), dp(28))
            visibility = View.GONE
        }
        emptyView = empty

        headerContainer.addView(composer)
        headerContainer.addView(space(dp(10)))
        headerContainer.addView(errBanner)
        headerContainer.addView(empty)

        val addBtnHeader = pillButton("Add note", palette.accent, palette.onAccent, Color.TRANSPARENT) {
            listView.smoothScrollToPositionFromTop(0, 0, 250)
            mainHandler.postDelayed({
                noteInput.requestFocus()
                showKeyboard(noteInput)
            }, 260)
        }.apply {
            visibility = View.GONE
        }
        addNoteHeaderBtn = addBtnHeader

        val refreshBtn = pillButton("Sync", palette.surface, palette.text, palette.border) {
            refreshNotes(silent = false)
        }

        val lockBtn = pillButton("Lock", palette.surfaceAlt, palette.text, palette.border) {
            WorkspaceConfig.clear(this)
            currentWorkspaceId = ""
            remoteNotes = emptyList()
            displayNotes = emptyList()
            expandedNoteIds.clear()
            editingNoteId = null
            armedDeleteId = null
            renderCurrentScreen()
        }

        topBar.addView(titleCol)
        topBar.addView(topSpacer)
        topBar.addView(addBtnHeader)
        topBar.addView(space(dp(6)))
        topBar.addView(refreshBtn)
        topBar.addView(space(dp(6)))
        topBar.addView(lockBtn)

        listView.addHeaderView(headerContainer, null, false)
        val adapter = NotesAdapter()
        notesAdapter = adapter
        listView.adapter = adapter

        listView.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) = Unit

            override fun onScroll(
                view: AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int,
            ) {
                val composerVanished = if (firstVisibleItem > 0) {
                    true
                } else if (view != null && view.childCount > 0) {
                    composer.bottom + view.getChildAt(0).top <= dp(12)
                } else {
                    false
                }
                addNoteHeaderBtn?.visibility = if (composerVanished) View.VISIBLE else View.GONE
            }
        })

        root.addView(topBar)
        root.addView(
            listView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        return root
    }

    private fun refreshNotes(silent: Boolean) {
        if (currentWorkspaceId.isEmpty()) return

        if (!NoteRepository.isOnline(this)) {
            rebuildDisplayNotes()
            updateSyncIndicator(isSyncing = false, hasError = false)
            return
        }

        if (!silent) {
            updateSyncIndicator(isSyncing = true, hasError = false)
        }

        NoteRepository.flushAndFetchAsync(
            context = this,
            workspaceId = currentWorkspaceId,
            onSuccess = { fetched ->
                remoteNotes = fetched
                rebuildDisplayNotes()
                showError(null)
                updateSyncIndicator(isSyncing = false, hasError = false)
            },
            onError = { err ->
                rebuildDisplayNotes()
                updateSyncIndicator(isSyncing = false, hasError = true)
                if (!silent) showError(err)
            }
        )
    }

    private fun rebuildDisplayNotes() {
        val pending = PendingNotesStore.getForWorkspace(this, currentWorkspaceId)
        displayNotes = pending + remoteNotes
        countView?.text = if (displayNotes.size == 1) "1 note" else "${displayNotes.size} notes"
        emptyView?.visibility = if (displayNotes.isEmpty()) View.VISIBLE else View.GONE
        notesAdapter?.notifyDataSetChanged()
    }

    private fun updateSyncIndicator(isSyncing: Boolean, hasError: Boolean) {
        val pendingCount = PendingNotesStore.getForWorkspace(this, currentWorkspaceId).size
        val online = NoteRepository.isOnline(this)

        syncStatusView?.apply {
            when {
                !online && pendingCount > 0 -> {
                    text = "Offline · $pendingCount pending"
                    setTextColor(0xFFD97706.toInt())
                }
                !online -> {
                    text = "Offline"
                    setTextColor(0xFFD97706.toInt())
                }
                isSyncing -> {
                    text = "Syncing..."
                    setTextColor(palette.muted)
                }
                hasError -> {
                    text = "Not synced"
                    setTextColor(palette.danger)
                }
                pendingCount > 0 -> {
                    text = "Syncing $pendingCount..."
                    setTextColor(0xFFD97706.toInt())
                }
                else -> {
                    text = "Synced"
                    setTextColor(palette.ok)
                }
            }
        }
    }

    private fun showError(msg: String?) {
        errorView?.apply {
            if (msg.isNullOrBlank()) {
                visibility = View.GONE
            } else {
                text = msg
                visibility = View.VISIBLE
            }
        }
    }

    private fun showNoteInfoDialog(item: NoteItem) {
        val created = if (item.isPending) {
            "Pending sync (saved offline)"
        } else {
            formatExactTime(item.createdAtMillis)
        }
        val edited = if (item.updatedAtMillis != null) {
            formatExactTime(item.updatedAtMillis)
        } else {
            "Not edited"
        }
        val status = if (item.isPending) "Pending offline upload" else "Synced"

        val dialogTheme = if (palette.isDark) {
            android.R.style.Theme_DeviceDefault_Dialog_Alert
        } else {
            android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        }

        AlertDialog.Builder(this, dialogTheme)
            .setTitle("Note Info")
            .setMessage("Created: $created\nEdited: $edited\nStatus: $status")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun openUrlPreferApp(rawUrl: String) {
        val uri = Uri.parse(rawUrl)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val appIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER
                }
                startActivity(appIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall back to default browser if no native app handles this URL
            } catch (_: Exception) {
            }
        }

        try {
            val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(browserIntent)
        } catch (_: Exception) {
            Toast.makeText(this, "Cannot open link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildFormattedNoteBody(rawText: String): SpannableStringBuilder {
        val lines = rawText.split("\n")
        val ssb = SpannableStringBuilder()
        val numberedLineRegex = Regex("""^(\s*)(\d{1,3})\.\s+(.*)$""")

        lines.forEachIndexed { index, line ->
            val isNumbered = numberedLineRegex.matches(line)
            if (index > 0) {
                ssb.append("\n")
                if (isNumbered) {
                    val gapStart = ssb.length
                    ssb.append("\n")
                    ssb.setSpan(
                        RelativeSizeSpan(0.38f),
                        gapStart,
                        ssb.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }

            val lineStart = ssb.length
            ssb.append(line)
            val lineEnd = ssb.length

            if (isNumbered) {
                ssb.setSpan(
                    LeadingMarginSpan.Standard(0, dp(16)),
                    lineStart,
                    lineEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            for (match in URL_REGEX.findAll(line)) {
                var url = match.value
                var endOffset = match.range.last + 1
                while (url.isNotEmpty() && url.last() in "),.!?;:") {
                    url = url.dropLast(1)
                    endOffset -= 1
                }
                if (url.isEmpty()) continue

                val spanStart = lineStart + match.range.first
                val spanEnd = lineStart + endOffset
                val targetUrl = url
                ssb.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            openUrlPreferApp(targetUrl)
                        }

                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = palette.link
                            ds.isUnderlineText = true
                        }
                    },
                    spanStart,
                    spanEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return ssb
    }

    private inner class NotesAdapter : BaseAdapter() {
        override fun getCount(): Int = displayNotes.size
        override fun getItem(position: Int): NoteItem = displayNotes[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBox(palette.surface, palette.border, dp(14), dp(1))
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            val metaRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }

            val infoBtn = smallActionBtn("i", palette.surfaceAlt, palette.muted) {
                showNoteInfoDialog(item)
            }
            metaRow.addView(infoBtn)

            if (item.isPending) {
                metaRow.addView(space(dp(6)))
                val pendingTag = TextView(this@MainActivity).apply {
                    text = "Pending"
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(0xFFD97706.toInt())
                }
                metaRow.addView(pendingTag)
            }

            val rowSpacer = View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
            }
            metaRow.addView(rowSpacer)

            val isEditing = editingNoteId == item.id
            if (!isEditing) {
                val copyBtn = smallActionBtn("Copy", palette.surfaceAlt, palette.text) {
                    val clipText = if (item.title.isNotEmpty()) "${item.title}\n${item.text}" else item.text
                    val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clip.setPrimaryClip(ClipData.newPlainText("Sharetxt", clipText))
                    Toast.makeText(this@MainActivity, "Copied", Toast.LENGTH_SHORT).show()
                }

                val editBtn = smallActionBtn("Edit", palette.surfaceAlt, palette.text) {
                    editingNoteId = item.id
                    armedDeleteId = null
                    mainHandler.removeCallbacks(pollRunnable)
                    notifyDataSetChanged()
                }

                val isArmed = armedDeleteId == item.id
                val deleteBtn = smallActionBtn(
                    if (isArmed) "Confirm?" else "Delete",
                    if (isArmed) palette.dangerBg else palette.surfaceAlt,
                    if (isArmed) palette.danger else palette.text
                ) {
                    if (armedDeleteId != item.id) {
                        armedDeleteId = item.id
                        notifyDataSetChanged()
                    } else {
                        armedDeleteId = null
                        NoteRepository.deleteNoteAsync(
                            context = this@MainActivity,
                            workspaceId = currentWorkspaceId,
                            noteId = item.id,
                            isPending = item.isPending,
                            onSuccess = {
                                if (item.isPending) {
                                    rebuildDisplayNotes()
                                    updateSyncIndicator(isSyncing = false, hasError = false)
                                } else {
                                    refreshNotes(silent = true)
                                }
                            },
                            onError = { err -> showError(err) }
                        )
                    }
                }

                metaRow.addView(copyBtn)
                metaRow.addView(space(dp(5)))
                metaRow.addView(editBtn)
                metaRow.addView(space(dp(5)))
                metaRow.addView(deleteBtn)
            }

            card.addView(metaRow)

            if (isEditing) {
                val editTitle = EditText(this@MainActivity).apply {
                    setText(item.title)
                    hint = "Title (optional)"
                    setHintTextColor(palette.muted)
                    setTextColor(palette.text)
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    isSingleLine = true
                    background = roundedBox(palette.bg, palette.border, dp(10), dp(1))
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }

                val editText = EditText(this@MainActivity).apply {
                    setText(item.text)
                    hint = "Note text or link..."
                    setHintTextColor(palette.muted)
                    setTextColor(palette.text)
                    textSize = 14.5f
                    minLines = 2
                    background = roundedBox(palette.bg, palette.border, dp(10), dp(1))
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    attachNumberedListWatcher(this)
                }

                val editActions = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    setPadding(0, dp(8), 0, 0)
                }

                val cancelBtn = smallActionBtn("Cancel", palette.surfaceAlt, palette.text) {
                    editingNoteId = null
                    mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                    notifyDataSetChanged()
                }

                val saveEditBtn = smallActionBtn("Save", palette.accent, palette.onAccent) {
                    val nextTitle = editTitle.text.toString().trim()
                    val nextText = editText.text.toString().trim()
                    if (nextTitle.isEmpty() && nextText.isEmpty()) return@smallActionBtn

                    hideKeyboard(editText)
                    editingNoteId = null
                    NoteRepository.updateNoteAsync(
                        context = this@MainActivity,
                        workspaceId = currentWorkspaceId,
                        noteId = item.id,
                        isPending = item.isPending,
                        title = nextTitle,
                        text = nextText,
                        onSuccess = {
                            mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                            if (item.isPending) {
                                rebuildDisplayNotes()
                            } else {
                                refreshNotes(silent = true)
                            }
                        },
                        onError = { err ->
                            mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                            showError(err)
                        }
                    )
                }

                editActions.addView(cancelBtn)
                editActions.addView(space(dp(6)))
                editActions.addView(saveEditBtn)

                card.addView(editTitle)
                card.addView(space(dp(6)))
                card.addView(editText)
                card.addView(editActions)
                return card
            }

            if (item.title.isNotEmpty()) {
                val titleView = TextView(this@MainActivity).apply {
                    text = item.title
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(palette.text)
                    setPadding(0, 0, 0, dp(4))
                }
                card.addView(titleView)
            }

            if (item.text.isNotEmpty()) {
                val isLong = item.text.length > 220 || item.text.count { it == '\n' } >= 4
                val isExpanded = expandedNoteIds.contains(item.id)

                val bodyView = TextView(this@MainActivity).apply {
                    text = buildFormattedNoteBody(item.text)
                    textSize = 14.5f
                    setTextColor(palette.text)
                    setLineSpacing(dp(3).toFloat(), 1f)
                    highlightColor = Color.TRANSPARENT
                    if (isLong && !isExpanded) {
                        maxLines = 4
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    movementMethod = LinkMovementMethod.getInstance()
                }
                card.addView(bodyView)

                if (isLong) {
                    val toggleBtn = smallActionBtn(
                        if (isExpanded) "Show less" else "View more",
                        palette.surfaceAlt,
                        palette.link
                    ) {
                        if (isExpanded) {
                            expandedNoteIds.remove(item.id)
                        } else {
                            expandedNoteIds.add(item.id)
                        }
                        notifyDataSetChanged()
                    }.apply {
                        val lp = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                        lp.topMargin = dp(8)
                        layoutParams = lp
                    }
                    card.addView(toggleBtn)
                }
            }

            return card
        }
    }

    private fun pillButton(
        label: String,
        bgColor: Int,
        fgColor: Int,
        borderColor: Int,
        onClick: (Button) -> Unit,
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(fgColor)
            background = roundedBox(bgColor, borderColor, dp(10), if (borderColor == Color.TRANSPARENT) 0 else dp(1))
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            stateListAnimator = null
            setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener { onClick(this) }
        }
    }

    private fun smallActionBtn(
        label: String,
        bgColor: Int,
        fgColor: Int,
        onClick: () -> Unit,
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(fgColor)
            background = roundedBox(bgColor, Color.TRANSPARENT, dp(8), 0)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            stateListAnimator = null
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { onClick() }
        }
    }

    private fun roundedBox(fill: Int, stroke: Int, radiusPx: Int, strokePx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fill)
            if (strokePx > 0) {
                setStroke(strokePx, stroke)
            }
        }
    }

    private fun space(widthPx: Int): View =
        View(this).apply { layoutParams = LinearLayout.LayoutParams(widthPx, widthPx) }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun attachNumberedListWatcher(editText: EditText) {
        val itemRegex = Regex("""^(\s*)(\d{1,3})\.\s+(.+)$""")
        val emptyRegex = Regex("""^(\s*)(\d{1,3})\.\s*$""")

        editText.addTextChangedListener(object : TextWatcher {
            private var isUpdating = false
            private var pendingAction: (() -> Unit)? = null

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isUpdating || s == null || count != 1 || before != 0) return
                if (s[start] != '\n') return

                val prevLineStart = s.lastIndexOf('\n', start - 1) + 1
                val prevLine = s.subSequence(prevLineStart, start).toString()

                val emptyMatch = emptyRegex.matchEntire(prevLine)
                if (emptyMatch != null) {
                    val removeFrom = prevLineStart
                    val removeTo = start + 1
                    pendingAction = {
                        editText.text?.delete(removeFrom, removeTo)
                    }
                    return
                }

                val itemMatch = itemRegex.matchEntire(prevLine)
                if (itemMatch != null) {
                    val indent = itemMatch.groupValues[1]
                    val nextNum = (itemMatch.groupValues[2].toIntOrNull() ?: 0) + 1
                    val insertAt = start + 1
                    val insertion = "$indent$nextNum. "
                    pendingAction = {
                        editText.text?.insert(insertAt, insertion)
                    }
                }
            }

            override fun afterTextChanged(s: Editable?) {
                val action = pendingAction ?: return
                pendingAction = null
                isUpdating = true
                try {
                    action()
                } finally {
                    isUpdating = false
                }
            }
        })
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun formatExactTime(millis: Long): String =
        SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault()).format(Date(millis))

    companion object {
        private const val POLL_INTERVAL_MS = 5_000L
        private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    }
}
