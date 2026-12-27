package moe.via.browser.feature.settings.pages

import android.os.SystemClock
import android.os.Build
import android.graphics.Rect
import android.view.View
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.FrameLayout
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import moe.via.browser.R
import moe.via.browser.feature.library.ui.NativeLibrarySearch
import moe.via.browser.storage.preferences.BrowserSettings
import moe.via.browser.feature.settings.SettingsRoute
import moe.via.browser.storage.preferences.ActionBinding
import moe.via.browser.feature.settings.SettingsItem
import moe.via.browser.feature.settings.ui.*
import moe.via.browser.ui.components.PageScaffold
import moe.via.browser.ui.components.addResetAction
import moe.via.browser.ui.settings.revealSetting
import moe.via.browser.ui.components.NativeToolbarTap
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.theme.ThemedActivity
import moe.via.browser.ui.theme.palette
import moe.via.browser.ui.theme.fonts.NativeTypography
import moe.via.browser.ui.components.recycler.NativeRecyclerView
import moe.via.browser.ui.components.recycler.NativeRecyclerEdgeEffect
import androidx.recyclerview.widget.LinearLayoutManager

/** Standard settings content delegates values to page providers and navigation to its Fragment. */
internal class SettingsPageContent(private val activity: ThemedActivity, private val route: SettingsRoute,
    private val binding: ActionBinding?, private val entry: Int?, applyInsets: Boolean, private val back: () -> Unit,
    private val navigate: (SettingsRoute, ActionBinding?, Int?) -> Unit, private val external: (SettingsCommand) -> Unit) : AutoCloseable {
    private val settings = BrowserSettings(activity)
    private val page = PageScaffold(activity, activity.getString(route.titleRes), ::toolbarBack, applyInsets)
    private val host: SettingsHost = SettingsHost(activity, settings, { navigate(it, null, null) }, ::render, ::command)
    private val adapter = SettingsRowAdapter(activity, ::render)
    private val list = NativeRecyclerView(activity).apply {
        id = R.id.settings_page_list
        layoutManager = LinearLayoutManager(activity)
        clipToPadding = false
        NativeRecyclerEdgeEffect.install(this)
        this.adapter = this@SettingsPageContent.adapter
    }
    private val core by lazy { CoreSettingsPages(host) }
    private val general by lazy { GeneralSettingsPage(host) }
    private val toolbar by lazy { ToolbarSettingsPage(host) }
    private val operations by lazy { OperationSettingsPage(host) { navigate(SettingsRoute.ACTIONS, it, null) } }
    private val night by lazy { NightSettingsPage(host) }
    private val ssl by lazy { SslSettingsPage(host) }
    private val longPressMenu by lazy { LongPressMenuSettingsPage(host) }
    private val search by lazy {
        SettingsSearch(activity, ::rows, { destination, target -> navigate(destination, null, target) }, ::hideSearchKeyboard)
    }
    private val searchInput = if (route != SettingsRoute.ROOT) null else NativeTypography.edit(activity).apply {
        id = R.id.settings_search_field
    }
    private val emptySearch = if (route != SettingsRoute.ROOT) null else NativeTypography.text(activity).apply {
        text = "¯\\_(ツ)_/¯"
        contentDescription = activity.getString(R.string.settings_search_empty)
        textSize = 22f
        setTextColor(activity.palette.secondary)
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private var searchStyle: NativeLibrarySearch? = null
    private var headerTaps = 0
    private var lastHeaderTap = 0L
    private var leavingByToolbar = false
    val view get() = page.root

    init {
        val input = searchInput
        if (input == null) page.showContent(list, bottomInsets = list)
        else {
            val results = FrameLayout(activity).apply {
                addView(list, FrameLayout.LayoutParams(-1, -1))
                addView(requireNotNull(emptySearch), FrameLayout.LayoutParams(-1, -1))
            }
            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                isFocusableInTouchMode = true
                defaultFocusHighlightEnabled = false
                addView(input, LinearLayout.LayoutParams(-1, -2))
                addView(results, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            searchStyle = NativeLibrarySearch(input)
            input.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE) { hideSearchKeyboard(); true } else false
            }
            input.doAfterTextChanged {
                renderSearch()
                list.scrollToPosition(0)
            }
            page.showContent(content, bottomInsets = results)
            fitSearchResults(results)
            content.requestFocus()
        }
        if (route in setOf(SettingsRoute.ROOT, SettingsRoute.GENERAL, SettingsRoute.PRIVACY, SettingsRoute.NIGHT, SettingsRoute.OPERATIONS, SettingsRoute.VIDEO_GESTURES)) {
            list.itemAnimator = null
        }
        NativeToolbarTap.bind(page.toolbar) { list.smoothScrollToPosition(0) }
        if (route == SettingsRoute.ROOT) page.titleView.setOnClickListener { headerTapped() }
        if (route == SettingsRoute.SSL) page.addTextAction(activity.getString(R.string.settings_help), ssl::help)
        if (route == SettingsRoute.LONG_PRESS_MENU) page.addResetAction(R.string.settings_reset_long_press_confirm, longPressMenu::reset)
    }
    fun render() {
        if (searchInput == null) adapter.submit(rows(route))
        else {
            search.invalidate()
            renderSearch()
        }
    }

    private fun renderSearch() {
        val rows = search.rows(searchInput?.text?.toString().orEmpty(), settings.preferences.labsEnabled)
        adapter.submit(rows)
        emptySearch?.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        list.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun fitSearchResults(results: FrameLayout) {
        val position = IntArray(2)
        val visible = Rect()
        fun update() {
            if (!results.isLaidOut) return
            val insets = ViewCompat.getRootWindowInsets(results) ?: return
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            results.getLocationOnScreen(position)
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                val windowBottom = activity.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.bottom
                if (insets.isVisible(WindowInsetsCompat.Type.ime()))
                    (position[1] + results.height - windowBottom + insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
                        .coerceIn(0, results.height)
                else safe.bottom
            } else {
                results.getWindowVisibleDisplayFrame(visible)
                maxOf(safe.bottom, position[1] + results.height - visible.bottom).coerceAtMost(results.height)
            }
            if (results.paddingBottom != bottom)
                results.setPadding(results.paddingLeft, results.paddingTop, results.paddingRight, bottom)
        }
        ViewCompat.setOnApplyWindowInsetsListener(results) { _, insets -> results.post { update() }; insets }
        results.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update() }
        ViewCompat.requestApplyInsets(results)
    }

    fun searching() = !searchInput?.text.isNullOrEmpty()

    fun consumeBack(): Boolean {
        if (leavingByToolbar || !searching()) return false
        hideSearchKeyboard()
        searchInput?.setText("")
        return true
    }

    private fun toolbarBack() {
        hideSearchKeyboard()
        leavingByToolbar = true
        try { back() } finally { leavingByToolbar = false }
    }

    private fun hideSearchKeyboard() {
        val input = searchInput ?: return
        activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
    }

    private fun rows(route: SettingsRoute): List<SettingsItem> = when (route) {
        SettingsRoute.ROOT -> core.root()
        SettingsRoute.GENERAL -> general.rows()
        SettingsRoute.PRIVACY -> core.privacy()
        SettingsRoute.ADVANCED -> core.advanced()
        SettingsRoute.LABS -> core.labs()
        SettingsRoute.TOOLBAR -> toolbar.rows()
        SettingsRoute.NIGHT -> night.rows()
        SettingsRoute.SSL -> ssl.rows()
        SettingsRoute.OPERATIONS -> operations.rows()
        SettingsRoute.VIDEO_GESTURES -> operations.videoGestures()
        SettingsRoute.KEYBOARD -> operations.keyboard()
        SettingsRoute.ACTIONS -> operations.actions(requireNotNull(binding))
        SettingsRoute.LONG_PRESS_MENU -> longPressMenu.rows()
        else -> error("This settings route owns a separate page: $route")
    }

    fun created(restored: Boolean) {
        render()
        if (entry != null && !restored) {
            val position = adapter.positionOf(entry)
            list.revealSetting(position)
        }
        if (route == SettingsRoute.ACTIONS && !restored) list.post {
            val selected = adapter.selectedPosition()
            if (selected >= 0) (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(selected, 0)
        }
    }
    private fun headerTapped() {
        val now = SystemClock.elapsedRealtime()
        headerTaps = if (now - lastHeaderTap < 500) headerTaps + 1 else 1
        lastHeaderTap = now
        if (headerTaps == 5) { settings.preferences.labsEnabled = !settings.preferences.labsEnabled; headerTaps = 0; render() }
    }
    private fun command(value: SettingsCommand) {
        when (value) {
            SettingsCommand.HOMEPAGE -> core.homepage()
            SettingsCommand.LANGUAGE -> LanguageSettingsDialog(host).show()
            SettingsCommand.SSL -> ssl.open()
            SettingsCommand.ACTION_CHOSEN -> back()
            else -> external(value)
        }
    }
    override fun close() {
        searchStyle?.close()
        searchStyle = null
        list.dispose()
        list.adapter = null
    }
}
