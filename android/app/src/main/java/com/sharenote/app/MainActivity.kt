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
import android.text.style.ClickableSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

private enum class ActiveScreen { FEED, SETTINGS, EDIT }

class MainActivity : Activity() {

    private lateinit var palette: ThemePalette
    private lateinit var rootView: FrameLayout
    private lateinit var connectivityManager: ConnectivityManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (shouldPollNotes()) {
                refreshNotes(silent = true)
            }
            if (canShowFeed()) {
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
    private var activeScreen: ActiveScreen = ActiveScreen.FEED

    private var remoteNotes: List<NoteItem> = emptyList()
    private var displayNotes: List<NoteItem> = emptyList()
    private val expandedNoteIds = HashSet<String>()
    private var armedDeleteId: String? = null
    private var editingNoteItem: NoteItem? = null
    private var isReordering: Boolean = false
    private var callbackRegistered = false

    private var syncStatusView: TextView? = null
    private var doneReorderBtn: Button? = null
    private var addNoteHeaderBtn: Button? = null
    private var listViewRef: ListView? = null
    private var titleInputRef: EditText? = null
    private var noteInputRef: EditText? = null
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
        if (canShowFeed()) {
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

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (activeScreen == ActiveScreen.EDIT && currentWorkspaceId.isNotEmpty()) {
            editingNoteItem = null
            activeScreen = ActiveScreen.FEED
            renderCurrentScreen()
            return
        }
        if (activeScreen == ActiveScreen.SETTINGS && currentWorkspaceId.isNotEmpty()) {
            activeScreen = ActiveScreen.FEED
            renderCurrentScreen()
            return
        }
        super.onBackPressed()
    }

    private fun canShowFeed(): Boolean =
        currentWorkspaceId.isNotEmpty() && activeScreen == ActiveScreen.FEED

    private fun shouldPollNotes(): Boolean =
        canShowFeed() &&
            editingNoteItem == null &&
            !hasActiveSelection() &&
            titleInputRef?.hasFocus() != true &&
            noteInputRef?.hasFocus() != true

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

    private fun dialogStyle(): Int = if (palette.isDark) {
        android.R.style.Theme_DeviceDefault_Dialog_Alert
    } else {
        android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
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

        AlertDialog.Builder(this, dialogStyle())
            .setTitle("Theme")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                dialog.dismiss()
                applySelectedTheme(modes[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDisplayModeDialog() {
        val modes = NoteDisplayMode.entries.toTypedArray()
        val labels = modes.map { it.label }.toTypedArray()
        val currentIdx = modes.indexOf(AppSettings.getDisplayMode(this)).coerceAtLeast(0)

        AlertDialog.Builder(this, dialogStyle())
            .setTitle("Note Card Display")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                dialog.dismiss()
                AppSettings.setDisplayMode(this, modes[which])
                expandedNoteIds.clear()
                renderCurrentScreen()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderCurrentScreen() {
        titleInputRef = null
        noteInputRef = null
        rootView.removeAllViews()
        when {
            currentWorkspaceId.isEmpty() -> {
                editingNoteItem = null
                mainHandler.removeCallbacks(pollRunnable)
                rootView.addView(buildGateView())
            }
            activeScreen == ActiveScreen.EDIT && editingNoteItem != null -> {
                mainHandler.removeCallbacks(pollRunnable)
                rootView.addView(buildEditView(editingNoteItem!!))
            }
            activeScreen == ActiveScreen.SETTINGS -> {
                mainHandler.removeCallbacks(pollRunnable)
                rootView.addView(buildSettingsView())
            }
            else -> {
                activeScreen = ActiveScreen.FEED
                rootView.addView(buildFeedView())
                rebuildDisplayNotes()
                refreshNotes(silent = false)
                mainHandler.removeCallbacks(pollRunnable)
                mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
            }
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

        val title = TextView(this).apply {
            text = "Sharetxt"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.text)
        }

        val subtitle = TextView(this).apply {
            text = "Enter your access code once. Saved on this phone for silent sharing."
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
                    activeScreen = ActiveScreen.FEED
                    renderCurrentScreen()
                }
            }
        }

        actionRow.addView(showBtn)
        actionRow.addView(spacer)
        actionRow.addView(openBtn)

        card.addView(title)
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

    private fun buildSettingsView(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }

        val backBtn = pillButton("← Back", palette.surface, palette.text, palette.border) {
            activeScreen = ActiveScreen.FEED
            renderCurrentScreen()
        }

        val heading = TextView(this).apply {
            text = "Settings"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.text)
            setPadding(dp(12), 0, 0, 0)
        }

        topBar.addView(backBtn)
        topBar.addView(heading)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Section: Appearance
        content.addView(sectionHeader("Appearance"))
        content.addView(
            settingRow(
                title = "Theme",
                value = ThemeEngine.getMode(this).label,
                subtitle = "System (Material You), AMOLED Black, Dark, or Light",
            ) {
                showThemeDialog()
            }
        )
        content.addView(space(dp(8)))
        content.addView(
            settingRow(
                title = "Note Display",
                value = AppSettings.getDisplayMode(this).label,
                subtitle = "Title + Preview, Title Only (2 lines if untitled), or Full",
            ) {
                showDisplayModeDialog()
            }
        )

        content.addView(space(dp(18)))
        content.addView(sectionHeader("Notes & Sync"))
        content.addView(
            settingRow(
                title = "Reorder Notes",
                value = if (isReordering) "Active" else "Open",
                subtitle = "Move notes to Top, Bottom, Up, or Down",
            ) {
                isReordering = true
                editingNoteItem = null
                armedDeleteId = null
                activeScreen = ActiveScreen.FEED
                renderCurrentScreen()
                Toast.makeText(
                    this,
                    "Reorder your notes, then tap Done to save",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
        content.addView(space(dp(8)))
        val pendingList = PendingNotesStore.getForWorkspace(this, currentWorkspaceId)
        val pendingCount = pendingList.size
        val syncLabel = when {
            !NoteRepository.isOnline(this) && pendingCount > 0 -> "Offline ($pendingCount)"
            !NoteRepository.isOnline(this) -> "Offline"
            pendingCount > 0 -> "$pendingCount pending"
            else -> "Synced"
        }
        content.addView(
            settingRow(
                title = "Sync Notes",
                value = syncLabel,
                subtitle = "Notes auto-sync when online. Tap to sync right now.",
            ) {
                if (!NoteRepository.isOnline(this)) {
                    Toast.makeText(this, "You're offline — will sync automatically when online", Toast.LENGTH_SHORT).show()
                    return@settingRow
                }
                Toast.makeText(this, "Syncing...", Toast.LENGTH_SHORT).show()
                NoteRepository.flushAndFetchAsync(
                    context = this,
                    workspaceId = currentWorkspaceId,
                    onSuccess = { fetched ->
                        remoteNotes = fetched
                        renderCurrentScreen()
                        Toast.makeText(this, "Synced", Toast.LENGTH_SHORT).show()
                    },
                    onError = { err ->
                        Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        )

        // Section: Statistics
        val allLoaded = pendingList + remoteNotes
        val totalCount = allLoaded.size
        val syncedCount = remoteNotes.size
        val totalChars = allLoaded.sumOf { it.title.length + it.text.length }
        val numFmt = NumberFormat.getIntegerInstance()

        content.addView(space(dp(18)))
        content.addView(sectionHeader("Statistics"))
        content.addView(
            statsCard(
                listOf(
                    "Total Saved Notes" to numFmt.format(totalCount),
                    "Synced Notes" to if (pendingCount > 0) {
                        "${numFmt.format(syncedCount)} (${numFmt.format(pendingCount)} pending)"
                    } else {
                        numFmt.format(syncedCount)
                    },
                    "Total Characters Saved" to numFmt.format(totalChars),
                )
            )
        )

        // Section: Workspace
        content.addView(space(dp(18)))
        content.addView(sectionHeader("Workspace"))
        content.addView(
            settingRow(
                title = "Logout from Workspace",
                value = "Logout",
                subtitle = "Clears saved access code and cached notes from this phone",
            ) {
                AlertDialog.Builder(this, dialogStyle())
                    .setTitle("Logout from Workspace?")
                    .setMessage("Silent sharing will pause until you enter an access code again.")
                    .setPositiveButton("Logout") { _, _ ->
                        WorkspaceConfig.clear(this)
                        currentWorkspaceId = ""
                        remoteNotes = emptyList()
                        displayNotes = emptyList()
                        expandedNoteIds.clear()
                        isReordering = false
                        editingNoteItem = null
                        armedDeleteId = null
                        activeScreen = ActiveScreen.FEED
                        renderCurrentScreen()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        )

        val versionFooter = TextView(this).apply {
            text = "Sharetxt v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(palette.muted)
            setPadding(0, dp(26), 0, dp(14))
        }
        content.addView(versionFooter)

        scroll.addView(content)
        outer.addView(topBar)
        outer.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        return outer
    }

    private fun buildEditView(item: NoteItem): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val titleEdit = EditText(this).apply {
            setText(item.title)
            hint = "Title (optional)"
            setHintTextColor(palette.muted)
            setTextColor(palette.text)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = roundedBox(palette.surface, palette.border, dp(12), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val bodyEdit = EditText(this).apply {
            setText(item.text)
            hint = "Note text or link..."
            setHintTextColor(palette.muted)
            setTextColor(palette.text)
            textSize = 15f
            minLines = 7
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = roundedBox(palette.surface, palette.border, dp(12), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            attachNumberedListWatcher(this)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }

        val cancelBtn = pillButton("← Cancel", palette.surface, palette.text, palette.border) {
            hideKeyboard(bodyEdit)
            editingNoteItem = null
            activeScreen = ActiveScreen.FEED
            renderCurrentScreen()
        }

        val heading = TextView(this).apply {
            text = "Edit Note"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.text)
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val saveBtn = pillButton("Save", palette.accent, palette.onAccent, Color.TRANSPARENT) { btn ->
            val nextTitle = titleEdit.text.toString().trim()
            val nextText = bodyEdit.text.toString().trim()
            if (nextTitle.isEmpty() && nextText.isEmpty()) {
                Toast.makeText(this, "Note cannot be empty", Toast.LENGTH_SHORT).show()
                return@pillButton
            }
            if (!item.isPending && !NoteRepository.isOnline(this)) {
                Toast.makeText(
                    this,
                    "You're offline — editing synced notes requires internet",
                    Toast.LENGTH_SHORT
                ).show()
                return@pillButton
            }

            btn.isEnabled = false
            btn.text = "Saving..."
            hideKeyboard(bodyEdit)

            NoteRepository.updateNoteAsync(
                context = this,
                workspaceId = currentWorkspaceId,
                noteId = item.id,
                isPending = item.isPending,
                title = nextTitle,
                text = nextText,
                onSuccess = {
                    val now = System.currentTimeMillis()
                    if (!item.isPending) {
                        remoteNotes = remoteNotes.map {
                            if (it.id == item.id) {
                                it.copy(title = nextTitle, text = nextText, updatedAtMillis = now)
                            } else {
                                it
                            }
                        }
                        WorkspaceConfig.saveCachedNotes(this, currentWorkspaceId, remoteNotes)
                    }
                    editingNoteItem = null
                    activeScreen = ActiveScreen.FEED
                    renderCurrentScreen()
                    Toast.makeText(this, "Updated", Toast.LENGTH_SHORT).show()
                },
                onError = { err ->
                    btn.isEnabled = true
                    btn.text = "Save"
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                }
            )
        }

        topBar.addView(cancelBtn)
        topBar.addView(heading)
        topBar.addView(saveBtn)

        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }

        val listBtn = smallActionBtn("1. List", palette.surfaceAlt, palette.text) {
            insertNumberedStart(bodyEdit)
        }
        val statusHint = TextView(this).apply {
            text = if (item.isPending) "Offline note · Saved locally until synced" else "Synced note"
            textSize = 12f
            setTextColor(palette.muted)
            setPadding(dp(10), 0, 0, 0)
        }
        toolsRow.addView(listBtn)
        toolsRow.addView(statusHint)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(titleEdit)
        content.addView(toolsRow)
        content.addView(bodyEdit)
        scroll.addView(content)

        outer.addView(topBar)
        outer.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        mainHandler.post {
            bodyEdit.requestFocus()
            bodyEdit.setSelection(bodyEdit.text?.length ?: 0)
            showKeyboard(bodyEdit)
        }
        return outer
    }

    private fun insertNumberedStart(editText: EditText) {
        val editable = editText.text ?: return
        val value = editable.toString()
        val pos = editText.selectionStart.coerceIn(0, value.length)
        val lineStart = if (pos > 0) value.lastIndexOf('\n', pos - 1) + 1 else 0
        val linePrefix = value.substring(lineStart, pos)

        if (linePrefix.trim().isEmpty()) {
            val prefix = "1. "
            editable.insert(pos, prefix)
            editText.setSelection((pos + prefix.length).coerceAtMost(editable.length))
        } else {
            val lines = value.split("\n")
            val hasNumbers = lines.all { it.isBlank() || Regex("""^\d+\.\s.*""").matches(it) }
            if (!hasNumbers) {
                var n = 1
                val formatted = lines.joinToString("\n") { line ->
                    if (line.isNotBlank()) "${n++}. $line" else line
                }
                editText.setText(formatted)
                editText.setSelection(formatted.length)
            }
        }
        editText.requestFocus()
    }

    private fun sectionHeader(text: String): TextView = TextView(this).apply {
        this.text = text.uppercase(Locale.getDefault())
        textSize = 11.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(palette.muted)
        setPadding(dp(4), 0, 0, dp(8))
    }

    private fun statsCard(rows: List<Pair<String, String>>): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(palette.surface, palette.border, dp(14), dp(1))
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

        rows.forEachIndexed { index, (label, statVal) ->
            if (index > 0) {
                card.addView(
                    View(this).apply {
                        setBackgroundColor(palette.border)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            1
                        )
                    }
                )
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val left = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(palette.text)
            }
            val mid = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
            }
            val right = TextView(this).apply {
                text = statVal
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.text)
            }
            row.addView(left)
            row.addView(mid)
            row.addView(right)
            card.addView(row)
        }
        return card
    }

    private fun settingRow(
        title: String,
        value: String,
        subtitle: String,
        onClick: () -> Unit,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(palette.surface, palette.border, dp(14), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleView = TextView(this).apply {
            text = title
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.text)
        }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        val valueView = TextView(this).apply {
            text = value
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.link)
            background = roundedBox(palette.surfaceAlt, Color.TRANSPARENT, dp(8), 0)
            setPadding(dp(9), dp(3), dp(9), dp(3))
        }

        val subView = TextView(this).apply {
            text = subtitle
            textSize = 12.5f
            setTextColor(palette.muted)
            setPadding(0, dp(4), 0, 0)
        }

        top.addView(titleView)
        top.addView(spacer)
        top.addView(valueView)
        row.addView(top)
        row.addView(subView)
        return row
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

        val syncText = TextView(this).apply {
            text = "Checking..."
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.muted)
        }
        syncStatusView = syncText

        titleCol.addView(title)
        titleCol.addView(syncText)

        val topSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        val listView = ListView(this).apply {
            setDivider(null)
            dividerHeight = dp(10)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            itemsCanFocus = true
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(0, 0, 0, dp(24))
        }
        listViewRef = listView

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
            isFocusableInTouchMode = true
            background = null
            setPadding(dp(6), dp(6), dp(6), dp(8))
            setOnTouchListener { v, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN && !v.hasFocus()) {
                    v.requestFocus()
                }
                false
            }
        }
        titleInputRef = titleInput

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
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isFocusableInTouchMode = true
            background = null
            setPadding(dp(6), dp(10), dp(6), dp(10))
            attachNumberedListWatcher(this)
            setOnTouchListener { v, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN && !v.hasFocus()) {
                    v.requestFocus()
                }
                false
            }
        }
        noteInputRef = noteInput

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
            val maxOrder = remoteNotes.maxOfOrNull { it.sortKey() } ?: 0L
            val nextOrder = maxOf(System.currentTimeMillis(), maxOrder + 1L)
            NoteRepository.addNoteAsync(
                context = this,
                workspaceId = currentWorkspaceId,
                title = noteTitle,
                text = noteBody,
                order = nextOrder,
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

        val doneBtn = pillButton("Done", palette.accent, palette.onAccent, Color.TRANSPARENT) {
            isReordering = false
            updateDoneReorderBtn()
            notesAdapter?.notifyDataSetChanged()
            Toast.makeText(this, "Order saved", Toast.LENGTH_SHORT).show()
        }.apply {
            visibility = if (isReordering) View.VISIBLE else View.GONE
        }
        doneReorderBtn = doneBtn

        val settingsBtn = pillButton("Settings", palette.surfaceAlt, palette.text, palette.border) {
            activeScreen = ActiveScreen.SETTINGS
            renderCurrentScreen()
        }

        topBar.addView(titleCol)
        topBar.addView(topSpacer)
        topBar.addView(addBtnHeader)
        topBar.addView(space(dp(6)))
        topBar.addView(doneBtn)
        topBar.addView(space(dp(6)))
        topBar.addView(settingsBtn)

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

    private fun updateDoneReorderBtn() {
        doneReorderBtn?.visibility = if (isReordering) View.VISIBLE else View.GONE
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
                val changed = fetched != remoteNotes
                remoteNotes = fetched
                if (changed) {
                    rebuildDisplayNotes()
                }
                showError(null)
                updateSyncIndicator(isSyncing = false, hasError = false)
            },
            onError = { err ->
                updateSyncIndicator(isSyncing = false, hasError = true)
                if (!silent) showError(err)
            }
        )
    }

    private fun rebuildDisplayNotes() {
        val pending = PendingNotesStore.getForWorkspace(this, currentWorkspaceId)
        val sortedRemote = remoteNotes.sortedByDescending { it.sortKey() }
        displayNotes = pending + sortedRemote
        countView?.text = if (displayNotes.size == 1) "1 note" else "${displayNotes.size} notes"
        emptyView?.visibility = if (displayNotes.isEmpty()) View.VISIBLE else View.GONE
        notesAdapter?.notifyDataSetChanged()
    }

    private fun hasActiveSelection(): Boolean {
        val lv = listViewRef ?: return false
        for (i in 0 until lv.childCount) {
            if (viewTreeHasSelection(lv.getChildAt(i))) return true
        }
        return false
    }

    private fun viewTreeHasSelection(view: View): Boolean {
        if (view is TextView && view !is EditText && view.hasSelection()) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (viewTreeHasSelection(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun swapNotesOrder(indexA: Int, indexB: Int) {
        if (indexA !in displayNotes.indices || indexB !in displayNotes.indices) return
        val itemA = displayNotes[indexA]
        val itemB = displayNotes[indexB]
        if (itemA.isPending || itemB.isPending) {
            Toast.makeText(this, "Wait for pending note to sync first", Toast.LENGTH_SHORT).show()
            return
        }

        var orderA = itemA.sortKey()
        var orderB = itemB.sortKey()
        if (orderA == orderB) {
            if (indexA < indexB) orderA += 1L else orderB += 1L
        }
        val nextA = orderB
        val nextB = orderA

        remoteNotes = remoteNotes.map {
            when (it.id) {
                itemA.id -> it.copy(order = nextA)
                itemB.id -> it.copy(order = nextB)
                else -> it
            }
        }.sortedByDescending { it.sortKey() }
        WorkspaceConfig.saveCachedNotes(this, currentWorkspaceId, remoteNotes)
        rebuildDisplayNotes()

        NoteRepository.swapOrderAsync(
            workspaceId = currentWorkspaceId,
            idA = itemA.id,
            orderA = nextA,
            idB = itemB.id,
            orderB = nextB,
            onSuccess = {},
            onError = { err -> showError(err) }
        )
    }

    private fun moveNoteToEdge(position: Int, toTop: Boolean) {
        if (position !in displayNotes.indices) return
        val item = displayNotes[position]
        if (item.isPending) {
            Toast.makeText(this, "Wait for pending note to sync first", Toast.LENGTH_SHORT).show()
            return
        }
        val remoteOnly = displayNotes.filterNot { it.isPending }
        if (remoteOnly.size < 2) return

        val nextOrder = if (toTop) {
            (remoteOnly.maxOfOrNull { it.sortKey() } ?: System.currentTimeMillis()) + 1L
        } else {
            (remoteOnly.minOfOrNull { it.sortKey() } ?: 0L) - 1L
        }

        remoteNotes = remoteNotes.map {
            if (it.id == item.id) it.copy(order = nextOrder) else it
        }.sortedByDescending { it.sortKey() }
        WorkspaceConfig.saveCachedNotes(this, currentWorkspaceId, remoteNotes)
        rebuildDisplayNotes()

        NoteRepository.updateSingleOrderAsync(
            workspaceId = currentWorkspaceId,
            noteId = item.id,
            order = nextOrder,
            onSuccess = {},
            onError = { err -> showError(err) }
        )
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

        AlertDialog.Builder(this, dialogStyle())
            .setTitle("Note Info")
            .setMessage("Created: $created\nEdited: $edited\nStatus: $status")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun openUrlPreferApp(rawUrl: String) {
        val normalized = if (
            rawUrl.startsWith("http://", ignoreCase = true) ||
            rawUrl.startsWith("https://", ignoreCase = true)
        ) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        val uri = Uri.parse(normalized)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val appIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    flags = Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER
                }
                startActivity(appIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall back to browser if no native app handles this URL
            } catch (_: Exception) {
            }
        }

        try {
            val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            startActivity(browserIntent)
        } catch (_: Exception) {
            try {
                val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(fallbackIntent)
            } catch (_: Exception) {
                Toast.makeText(this, "Cannot open link", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openDialPad(dialNumber: String) {
        val uri = Uri.parse("tel:$dialNumber")
        try {
            startActivity(Intent(Intent.ACTION_DIAL, uri))
        } catch (_: Exception) {
            try {
                val fallback = Intent(Intent.ACTION_DIAL, uri).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(fallback)
            } catch (_: Exception) {
                Toast.makeText(this, "Cannot open dial pad", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun appendTextWithPhones(ssb: SpannableStringBuilder, segment: String) {
        var lastIndex = 0
        for (match in PHONE_REGEX.findAll(segment)) {
            val start = match.range.first
            val end = match.range.last + 1
            val raw = match.value
            val prevChar = if (start > 0) segment[start - 1] else null
            val nextChar = if (end < segment.length) segment[end] else null
            if ((prevChar != null && prevChar.isLetterOrDigit()) ||
                (nextChar != null && nextChar.isLetterOrDigit())
            ) {
                continue
            }

            val cleanDial = buildString {
                raw.forEach { ch ->
                    if (ch.isDigit() || ch == '+') append(ch)
                }
            }
            val digitCount = cleanDial.count { it.isDigit() }
            if (digitCount !in 7..15) continue

            if (start > lastIndex) {
                ssb.append(segment.substring(lastIndex, start))
            }

            val spanStart = ssb.length
            ssb.append(raw)
            val spanEnd = ssb.length
            if (spanStart in 0 until spanEnd) {
                ssb.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            openDialPad(cleanDial)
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
            lastIndex = end
        }

        if (lastIndex < segment.length) {
            ssb.append(segment.substring(lastIndex))
        }
    }

    private fun buildFormattedNoteBody(rawText: String): SpannableStringBuilder {
        return try {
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

                var lastIndex = 0
                for (match in URL_REGEX.findAll(line)) {
                    if (match.range.first > lastIndex) {
                        appendTextWithPhones(ssb, line.substring(lastIndex, match.range.first))
                    }

                    var url = match.value
                    var trailing = ""
                    while (url.isNotEmpty() && url.last() in "),.!?;:") {
                        trailing = url.last() + trailing
                        url = url.dropLast(1)
                    }

                    if (url.isNotEmpty()) {
                        val spanStart = ssb.length
                        ssb.append(url)
                        val spanEnd = ssb.length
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

                    if (trailing.isNotEmpty()) {
                        appendTextWithPhones(ssb, trailing)
                    }
                    lastIndex = match.range.last + 1
                }

                if (lastIndex < line.length) {
                    appendTextWithPhones(ssb, line.substring(lastIndex))
                }
            }
            ssb
        } catch (_: Exception) {
            SpannableStringBuilder(rawText)
        }
    }

    private fun attachSelectableLinkTouch(tv: TextView) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        var downX = 0f
        var downY = 0f
        var downTime = 0L

        tv.setOnTouchListener { v, event ->
            val widget = v as TextView
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downTime = event.eventTime
                }
                MotionEvent.ACTION_UP -> {
                    val dist = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()).toFloat()
                    val elapsed = event.eventTime - downTime
                    if (!widget.hasSelection() && dist < touchSlop && elapsed < longPressTimeout) {
                        val layout = widget.layout
                        val spanned = widget.text as? Spanned
                        if (layout != null && spanned != null) {
                            val x = event.x.toInt() - widget.totalPaddingLeft + widget.scrollX
                            val y = event.y.toInt() - widget.totalPaddingTop + widget.scrollY
                            if (y >= 0 && y < layout.height) {
                                val line = layout.getLineForVertical(y)
                                if (x >= layout.getLineLeft(line) && x <= layout.getLineRight(line)) {
                                    val off = layout.getOffsetForHorizontal(line, x.toFloat())
                                    val links = spanned.getSpans(off, off, ClickableSpan::class.java)
                                    if (links.isNotEmpty()) {
                                        links[0].onClick(widget)
                                        return@setOnTouchListener true
                                    }
                                }
                            }
                        }
                    }
                }
            }
            false
        }
    }

    private fun selectionHighlightColor(): Int =
        Color.argb(95, Color.red(palette.link), Color.green(palette.link), Color.blue(palette.link))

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

            if (isReordering) {
                val canUp = position > 0 && !item.isPending && !displayNotes[position - 1].isPending
                val canDown = position < displayNotes.lastIndex && !item.isPending && !displayNotes[position + 1].isPending

                val topBtn = smallActionBtn(
                    "Top",
                    palette.surfaceAlt,
                    if (canUp) palette.text else palette.muted
                ) {
                    if (canUp) moveNoteToEdge(position, toTop = true)
                }.apply { isEnabled = canUp }

                val upBtn = smallActionBtn(
                    "↑",
                    palette.surfaceAlt,
                    if (canUp) palette.text else palette.muted
                ) {
                    if (canUp) swapNotesOrder(position, position - 1)
                }.apply { isEnabled = canUp }

                val downBtn = smallActionBtn(
                    "↓",
                    palette.surfaceAlt,
                    if (canDown) palette.text else palette.muted
                ) {
                    if (canDown) swapNotesOrder(position, position + 1)
                }.apply { isEnabled = canDown }

                val bottomBtn = smallActionBtn(
                    "Bottom",
                    palette.surfaceAlt,
                    if (canDown) palette.text else palette.muted
                ) {
                    if (canDown) moveNoteToEdge(position, toTop = false)
                }.apply { isEnabled = canDown }

                metaRow.addView(topBtn)
                metaRow.addView(space(dp(4)))
                metaRow.addView(upBtn)
                metaRow.addView(space(dp(4)))
                metaRow.addView(downBtn)
                metaRow.addView(space(dp(4)))
                metaRow.addView(bottomBtn)
            } else {
                val copyBtn = smallActionBtn("Copy", palette.surfaceAlt, palette.text) {
                    val clipText = if (item.title.isNotEmpty()) "${item.title}\n${item.text}" else item.text
                    val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clip.setPrimaryClip(ClipData.newPlainText("Sharetxt", clipText))
                    Toast.makeText(this@MainActivity, "Copied", Toast.LENGTH_SHORT).show()
                }

                val editBtn = smallActionBtn("Edit", palette.surfaceAlt, palette.text) {
                    editingNoteItem = item
                    armedDeleteId = null
                    activeScreen = ActiveScreen.EDIT
                    renderCurrentScreen()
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

            if (item.title.isNotEmpty()) {
                val titleView = TextView(this@MainActivity).apply {
                    text = item.title
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(palette.text)
                    highlightColor = selectionHighlightColor()
                    setPadding(0, 0, 0, dp(4))
                    setTextIsSelectable(true)
                }
                card.addView(titleView)
            }

            if (item.text.isNotEmpty()) {
                val displayMode = AppSettings.getDisplayMode(this@MainActivity)
                val isExpanded = expandedNoteIds.contains(item.id)
                val hasTitle = item.title.isNotEmpty()

                val isCollapsible = when (displayMode) {
                    NoteDisplayMode.FULL -> false
                    NoteDisplayMode.PREVIEW ->
                        item.text.length > 220 || item.text.count { it == '\n' } >= 4
                    NoteDisplayMode.COMPACT ->
                        if (hasTitle) true else (item.text.length > 90 || item.text.contains('\n'))
                }

                val showBody = when (displayMode) {
                    NoteDisplayMode.COMPACT -> !hasTitle || isExpanded
                    else -> true
                }

                if (showBody) {
                    val bodyView = TextView(this@MainActivity).apply {
                        text = buildFormattedNoteBody(item.text)
                        textSize = 14.5f
                        setTextColor(palette.text)
                        highlightColor = selectionHighlightColor()
                        setLineSpacing(dp(3).toFloat(), 1f)
                        if (isCollapsible && !isExpanded) {
                            maxLines = if (displayMode == NoteDisplayMode.COMPACT) 2 else 4
                            ellipsize = TextUtils.TruncateAt.END
                        }
                        setTextIsSelectable(true)
                        attachSelectableLinkTouch(this)
                    }
                    card.addView(bodyView)
                }

                if (isCollapsible) {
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
        private val URL_REGEX = Regex("""(?:https?://|www\.)[^\s<>"']+""", RegexOption.IGNORE_CASE)
        private val PHONE_REGEX = Regex("""\+?\d[\d\s\-()]{5,}\d""")
    }
}
