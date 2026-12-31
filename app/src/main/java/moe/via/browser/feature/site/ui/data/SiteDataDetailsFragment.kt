package moe.via.browser.feature.site.ui.data

import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import moe.via.browser.R
import moe.via.browser.feature.pageinfo.SiteCookies
import moe.via.browser.feature.settings.SettingRow
import moe.via.browser.feature.settings.SettingsItem
import moe.via.browser.feature.settings.pages.SettingsRecordPage
import moe.via.browser.feature.settings.ui.SettingsRowAdapter
import moe.via.browser.feature.site.data.CookieDraft
import moe.via.browser.feature.site.data.OriginStorageEntry
import moe.via.browser.feature.site.data.SiteCookieCodec
import moe.via.browser.feature.site.data.SiteDataAddress
import moe.via.browser.feature.site.data.SiteDataEntry
import moe.via.browser.feature.site.data.SiteDataStore
import moe.via.browser.feature.site.data.StoredCookie
import moe.via.browser.ui.components.DividerLayout
import moe.via.browser.ui.components.NativeToolbarTap
import moe.via.browser.ui.components.PageScaffold
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.components.recycler.NativeRecyclerEdgeEffect
import moe.via.browser.ui.components.recycler.NativeRecyclerView
import moe.via.browser.ui.components.touchFeedback
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope
import moe.via.browser.ui.message.BrowserMessages
import moe.via.browser.ui.settings.NativeSettingViews
import moe.via.browser.ui.tasks.NativeViewJobs
import moe.via.browser.ui.theme.ThemedActivity
import moe.via.browser.ui.theme.fonts.NativeTypography
import moe.via.browser.ui.theme.palette
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Browse first: rows open details, long-press or "Edit" switches to multi-select. Destructive
 * actions live in the footer and only appear in the mode they apply to.
 */
class SiteDataDetailsFragment : SettingsRecordPage() {
    private data class CookieKey(
        val name: String,
        val normalizedDomain: String,
        val domainWide: Boolean,
        val path: String,
        val partitioned: Boolean,
    )

    private data class CookieItem(
        val key: CookieKey,
        val targetUrl: String,
        val view: SiteCookieView,
        val expiryHeaders: List<String>,
    )

    private data class LoadedDetails(
        val storages: List<OriginStorageEntry>,
        val cookies: List<CookieItem>,
    )

    private class Footer(
        val browse: LinearLayout,
        val select: LinearLayout,
        val add: TextView,
        val export: TextView,
        val clearSite: TextView,
        val selectAll: TextView,
        val delete: TextView,
    )

    private val window get() = requireActivity() as ThemedActivity
    private val site by lazy { requireNotNull(requireArguments().getString(SITE)) }
    private val addresses by lazy {
        requireArguments().getStringArrayList(ADDRESSES).orEmpty()
            .mapNotNull { SiteDataAddress.parse(it) }.filter { it.site == site }
    }
    private lateinit var store: SiteDataStore
    private var list: NativeRecyclerView? = null
    private var adapter: SettingsRowAdapter? = null
    private var footer: Footer? = null
    private var titleView: TextView? = null
    private var modeAction: TextView? = null
    private var dialogs: DialogScope? = null
    private var cookieDialogs: SiteCookieDialogs? = null
    private var jobs: NativeViewJobs? = null
    private var storages = emptyList<OriginStorageEntry>()
    private var cookies = emptyList<CookieItem>()
    private val selectedOrigins = linkedSetOf<String>()
    private val selectedCookies = linkedSetOf<CookieKey>()
    private var request = 0L
    private var loading = true
    private var loadFailed = false
    private var clearing = false
    private var selecting = false

    private val selectionCount get() = selectedOrigins.size + selectedCookies.size
    private val itemCount get() = storages.size + cookies.size

    override fun createPage(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val activity = window
        store = SiteDataStore(activity)
        val scope = DialogScope()
        dialogs = scope
        cookieDialogs = SiteCookieDialogs(activity, scope)
        val page = PageScaffold(activity, site, { if (!consumeBack()) closePage() }, appliesWindowInsets)
        titleView = page.titleView
        modeAction = page.toolbar.addTextAction(getString(R.string.site_data_edit)) {
            if (selecting) finishSelection() else beginSelection()
        }
        val rows = SettingsRowAdapter(activity, ::render)
        adapter = rows
        val recycler = NativeRecyclerView(activity).apply {
            id = R.id.settings_page_list
            layoutManager = LinearLayoutManager(activity)
            itemAnimator = null
            clipToPadding = false
            this.adapter = rows
            NativeRecyclerEdgeEffect.install(this)
        }
        list = recycler
        val bar = buildFooter()
        footer = bar
        val actions = DividerLayout(activity, atBottom = false).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar.browse, LinearLayout.LayoutParams(-1, -2))
            addView(bar.select, LinearLayout.LayoutParams(-1, -2))
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(recycler, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(actions, LinearLayout.LayoutParams(-1, -2))
        }
        NativeToolbarTap.bind(page.toolbar) { recycler.smoothScrollToPosition(0) }
        page.showContent(body, bottomInsets = actions)
        return page.root
    }

    private fun buildFooter(): Footer {
        val activity = window
        fun button(label: Int, destructive: Boolean = false, action: () -> Unit) = NativeTypography.text(activity).apply {
            setText(label)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(if (destructive) DESTRUCTIVE else activity.palette.text)
            minimumHeight = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            background = activity.touchFeedback()
            setOnClickListener { action() }
        }
        fun row(vararg views: View, end: View) = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            views.forEach { addView(it, LinearLayout.LayoutParams(-2, -2)) }
            addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(end, LinearLayout.LayoutParams(-2, -2))
        }
        val add = button(R.string.site_data_add_cookie) { addCookies() }
        val export = button(R.string.site_data_export) { cookieDialogs?.export(cookies.map { it.view }) }
        val clearSite = button(R.string.site_data_clear_all, destructive = true) { confirmClearSite() }
        val selectAll = button(R.string.site_data_select_all) { toggleSelectAll() }
        val delete = button(R.string.site_data_delete_selected, destructive = true) { confirmDeleteSelected() }
        return Footer(row(add, export, end = clearSite), row(selectAll, end = delete), add, export, clearSite, selectAll, delete)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        jobs = NativeViewJobs()
        reload()
    }

    private fun reload(after: (() -> Unit)? = null) {
        val loader = jobs ?: return
        val generation = ++request
        val sources = addresses
        val detailsSupported = SiteCookies.supportsDetails
        loading = true
        loadFailed = false
        render()
        fun submit(reported: Map<String, Long>) {
            if (request != generation) return
            loader.launch({
                val snapshot = store.siteDetails(site, sources, reported)
                LoadedDetails(
                    storages = snapshot.storages,
                    cookies = buildCookies(sources, snapshot.storages, snapshot.storedCookies, detailsSupported),
                )
            }, failed = {
                if (request == generation) {
                    loading = false
                    loadFailed = true
                    render()
                }
            }) { result ->
                if (request == generation) {
                    storages = result.storages
                    cookies = result.cookies
                    selectedOrigins.retainAll(storages.mapTo(mutableSetOf()) { it.address.origin })
                    selectedCookies.retainAll(cookies.mapTo(mutableSetOf()) { it.key })
                    if (selecting && itemCount == 0) selecting = false
                    loading = false
                    render()
                    after?.invoke()
                }
            }
        }
        runCatching { store.reportedOrigins(::submit) }.onFailure { submit(emptyMap()) }
    }

    private fun buildCookies(
        knownAddresses: List<SiteDataAddress>,
        originEntries: List<OriginStorageEntry>,
        storedCookies: List<StoredCookie>,
        detailsSupported: Boolean,
    ): List<CookieItem> {
        val merged = linkedMapOf<CookieKey, CookieItem>()
        val probeUrls = linkedSetOf<String>()
        knownAddresses.forEach {
            probeUrls.add(it.url)
            probeUrls.add("https://${it.host}/")
            probeUrls.add("http://${it.host}/")
        }
        originEntries.forEach { probeUrls.add("${it.address.origin}/") }
        storedCookies.forEach { stored ->
            val scheme = if (stored.secure) "https" else "http"
            probeUrls.add("$scheme://${stored.host}${stored.path}")
        }

        // CookieManager returns plaintext values, including HttpOnly cookies, for a matching URL.
        val visibleValues = HashMap<String, Map<String, String>>()
        fun visible(url: String) = visibleValues.getOrPut(url) {
            CookieManager.getInstance().getCookie(url).orEmpty().split(';').mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index).trim() to pair.substring(index + 1).trim()
            }.toMap()
        }

        val liveByKey = linkedMapOf<CookieKey, Pair<String, SiteCookies.Entry>>()
        if (detailsSupported) {
            for (url in probeUrls) {
                for (entry in SiteCookies.entries(url)) {
                    val domainWide = entry.domain.startsWith('.')
                    val bare = entry.domain.trimStart('.').lowercase()
                    val key = CookieKey(entry.name, bare, domainWide, entry.path, entry.partitioned)
                    if (key !in liveByKey) liveByKey[key] = url to entry
                }
            }
        }

        for (stored in storedCookies) {
            val domainWide = stored.hostKey.startsWith('.')
            val bare = stored.host.lowercase()
            val exactKey = CookieKey(stored.name, bare, domainWide, stored.path, stored.partitioned)
            val live = liveByKey.remove(exactKey)
                ?: liveByKey.entries.firstOrNull { (k, _) ->
                    k.name == stored.name && k.normalizedDomain == bare && k.path == stored.path
                }?.also { liveByKey.remove(it.key) }?.value
            val scheme = if (stored.secure) "https" else "http"
            val targetUrl = live?.first ?: "$scheme://${stored.host}${stored.path}"
            val headers = buildList {
                live?.second?.expiry?.let(::add)
                addAll(synthesizedExpiryHeaders(stored))
            }.distinct()
            val liveValue = live?.second?.raw?.let { parseLive(live.first, it)?.value }
            val value = when {
                !stored.encrypted -> stored.value
                liveValue != null -> liveValue
                else -> visible(targetUrl)[stored.name]
            }
            merged[exactKey] = CookieItem(
                key = exactKey,
                targetUrl = targetUrl,
                view = SiteCookieView(
                    name = stored.name,
                    value = value.orEmpty(),
                    valueReadable = value != null,
                    displayDomain = stored.hostKey.ifEmpty { stored.host },
                    host = bare,
                    domainWide = domainWide,
                    path = stored.path,
                    secure = stored.secure,
                    httpOnly = stored.httpOnly || live?.second?.httpOnly == true,
                    partitioned = stored.partitioned || live?.second?.partitioned == true,
                    sameSite = stored.sameSite,
                    expiresAt = stored.expiresAt,
                    createdAt = stored.createdAt,
                    bytes = stored.bytes,
                ),
                expiryHeaders = headers,
            )
        }

        for ((key, pair) in liveByKey) {
            val (url, entry) = pair
            val bare = entry.domain.trimStart('.')
            val matches = bare.equals(site, ignoreCase = true) ||
                bare.endsWith(".$site", ignoreCase = true) ||
                SiteDataAddress.parse(bare, allowBareHost = true)?.site.equals(site, ignoreCase = true)
            if (!matches) continue
            val parsed = parseLive(url, entry.raw)
            val value = parsed?.value ?: visible(url)[entry.name]
            merged[key] = CookieItem(
                key = key,
                targetUrl = url,
                view = SiteCookieView(
                    name = entry.name,
                    value = value.orEmpty(),
                    valueReadable = value != null,
                    displayDomain = entry.domain,
                    host = bare.lowercase(),
                    domainWide = key.domainWide,
                    path = entry.path,
                    secure = parsed?.secure ?: url.startsWith("https://"),
                    httpOnly = entry.httpOnly,
                    partitioned = entry.partitioned,
                    sameSite = sameSite(entry.raw),
                    expiresAt = parsed?.takeIf { it.persistent }?.expiresAt,
                    createdAt = null,
                    bytes = 0L,
                ),
                expiryHeaders = listOf(entry.expiry),
            )
        }

        if (!detailsSupported && merged.isEmpty()) {
            for (url in probeUrls) {
                val host = SiteDataAddress.parse(url)?.host ?: continue
                for ((name, value) in visible(url)) {
                    val key = CookieKey(name, host.lowercase(), false, "/", false)
                    if (key in merged) continue
                    merged[key] = CookieItem(
                        key = key,
                        targetUrl = url,
                        view = SiteCookieView(name, value, true, host, host.lowercase(), false, "/",
                            url.startsWith("https://"), false, false, -1, null, null, 0L),
                        expiryHeaders = listOf(
                            "$name=; Max-Age=0; Path=/",
                            "$name=; Max-Age=0; Path=/; Secure",
                            "$name=; Max-Age=0; Domain=.$host; Path=/",
                            "$name=; Max-Age=0; Domain=.$host; Path=/; Secure",
                        ),
                    )
                }
            }
        }

        return merged.values.sortedWith(compareBy<CookieItem>(
            { it.view.displayDomain.trimStart('.') }, { it.view.name }, { it.view.path }))
    }

    private fun parseLive(url: String, raw: String): Cookie? {
        if (raw.isEmpty()) return null
        val target = url.toHttpUrlOrNull() ?: return null
        return runCatching { Cookie.parse(target, raw) }.getOrNull()
    }

    private fun sameSite(raw: String): Int {
        val value = raw.split(';').map(String::trim)
            .firstOrNull { it.substringBefore('=').equals("samesite", true) }
            ?.substringAfter('=')?.trim()?.lowercase() ?: return -1
        return when (value) { "none" -> 0; "lax" -> 1; "strict" -> 2; else -> -1 }
    }

    private fun synthesizedExpiryHeaders(stored: StoredCookie): List<String> {
        val path = stored.path.ifEmpty { "/" }
        val domainAttr = if (stored.hostKey.startsWith('.')) "; Domain=${stored.hostKey}" else ""
        val secureAttr = if (stored.secure) "; Secure" else ""
        val httpOnlyAttr = if (stored.httpOnly) "; HttpOnly" else ""
        val partAttr = if (stored.partitioned) "; Partitioned" else ""
        return buildList {
            add("${stored.name}=; Max-Age=0$domainAttr; Path=$path$secureAttr$httpOnlyAttr$partAttr")
            if (stored.httpOnly) add("${stored.name}=; Max-Age=0$domainAttr; Path=$path$secureAttr$partAttr")
        }
    }

    private fun render() {
        val rows = adapter ?: return
        val bar = footer ?: return
        val idle = !loading && !loadFailed && !clearing
        titleView?.text = if (selecting) getString(R.string.site_data_items_selected, selectionCount) else site
        modeAction?.apply {
            setText(if (selecting) R.string.site_data_done else R.string.site_data_edit)
            visibility = if (selecting || itemCount > 0) View.VISIBLE else View.GONE
            isEnabled = !clearing
            alpha = if (isEnabled) 1f else .45f
        }
        bar.browse.visibility = if (selecting) View.GONE else View.VISIBLE
        bar.select.visibility = if (selecting) View.VISIBLE else View.GONE
        bar.clearSite.visibility = if (store.canClearSite) View.VISIBLE else View.GONE
        bar.add.isEnabled = idle
        bar.export.isEnabled = idle && cookies.any { it.view.valueReadable }
        bar.clearSite.isEnabled = idle && itemCount > 0
        bar.selectAll.setText(if (itemCount > 0 && selectionCount == itemCount) R.string.site_data_select_none else R.string.site_data_select_all)
        bar.selectAll.isEnabled = idle && itemCount > 0
        bar.delete.text = if (selectionCount > 0) getString(R.string.site_data_delete_count, selectionCount)
            else getString(R.string.site_data_delete_selected)
        bar.delete.isEnabled = idle && selectionCount > 0
        listOf(bar.add, bar.export, bar.clearSite, bar.selectAll, bar.delete).forEach { it.alpha = if (it.isEnabled) 1f else .4f }

        rows.submit(buildList {
            add(SettingsItem.section(sectionTitle(R.string.site_data_storage, storages.size)))
            val storageStatus = when {
                clearing -> R.string.site_data_clearing
                loadFailed -> R.string.site_data_storage_load_failed
                loading && storages.isEmpty() -> R.string.site_data_storage_loading
                storages.isEmpty() -> R.string.site_data_no_storage
                else -> null
            }
            storageStatus?.let { add(message(10_000 + it.and(0xFFF), it)) }
            storages.forEachIndexed { index, storage ->
                val origin = storage.address.origin
                val detail = formatStorageSummary(storage)
                if (selecting) {
                    add(SettingsItem.toggle(1_000 + index, origin, origin in selectedOrigins, detail,
                        enabled = !clearing, updateCheckOnClick = false) { checked ->
                        if (checked) selectedOrigins.add(origin) else selectedOrigins.remove(origin)
                    })
                } else {
                    add(SettingsItem.Entry(1_000 + index, SettingRow.Link(origin, detail, enabled = idle,
                        onLongClick = { beginSelection(origin = origin) }) { showStorage(storage) }))
                }
            }

            add(SettingsItem.section(sectionTitle(R.string.site_data_cookies, cookies.size)))
            val cookieStatus = when {
                clearing -> null
                loadFailed -> R.string.site_data_cookies_load_failed
                loading && cookies.isEmpty() -> R.string.site_data_cookies_loading
                cookies.isEmpty() -> R.string.site_data_no_cookies
                else -> null
            }
            cookieStatus?.let { add(message(20_000 + it.and(0xFFF), it)) }
            cookies.forEachIndexed { index, cookie ->
                val view = cookie.view
                val name = view.name.ifEmpty { getString(R.string.site_data_unnamed_cookie) }
                val detail = buildString {
                    append(view.displayDomain).append(view.path)
                    append(" · ").append(cookieDialogs?.expiry(view).orEmpty())
                    if (view.httpOnly) append(" · HttpOnly")
                    if (view.partitioned) append(" · ").append(getString(R.string.site_data_partitioned_cookie))
                }
                if (selecting) {
                    add(SettingsItem.toggle(2_000 + index, name, cookie.key in selectedCookies, detail,
                        enabled = !clearing, updateCheckOnClick = false) { checked ->
                        if (checked) selectedCookies.add(cookie.key) else selectedCookies.remove(cookie.key)
                    })
                } else {
                    add(SettingsItem.Entry(2_000 + index, SettingRow.Link(name, detail, enabled = idle,
                        onLongClick = { beginSelection(cookie = cookie.key) }) { showCookie(cookie) }))
                }
            }
            if (!store.canClearSite) add(message(30_001, R.string.site_data_site_clear_unavailable))
        })
    }

    private fun sectionTitle(label: Int, count: Int) = if (count > 0) "${getString(label)} · $count" else getString(label)

    private fun formatStorageSummary(storage: OriginStorageEntry): String {
        val total = formatSize(storage.bytes)
        val parts = buildList {
            if (storage.indexedDbBytes > 0) add(R.string.site_data_storage_indexeddb)
            if (storage.cacheStorageBytes > 0) add(R.string.site_data_storage_cache)
            if (storage.fileSystemBytes > 0) add(R.string.site_data_storage_filesystem)
            if (storage.otherBytes > 0) add(R.string.site_data_storage_service_worker)
        }
        return if (parts.isEmpty()) total else "$total · " + parts.joinToString(" · ") { getString(it) }
    }

    private fun formatSize(bytes: Long) = Formatter.formatShortFileSize(requireContext(), bytes)

    private fun message(id: Int, resource: Int) = SettingsItem.content(id, resource) {
        NativeSettingViews.label(window, detail = true).apply {
            setText(resource)
            setPaddingRelative(dp(16), dp(8), dp(16), dp(12))
        }
    }

    private fun beginSelection(origin: String? = null, cookie: CookieKey? = null) {
        if (clearing || loading || itemCount == 0) return
        selecting = true
        origin?.let(selectedOrigins::add)
        cookie?.let(selectedCookies::add)
        render()
    }

    private fun finishSelection() {
        selecting = false
        selectedOrigins.clear()
        selectedCookies.clear()
        render()
    }

    private fun toggleSelectAll() {
        if (selectionCount == itemCount) {
            selectedOrigins.clear()
            selectedCookies.clear()
        } else {
            storages.mapTo(selectedOrigins) { it.address.origin }
            cookies.mapTo(selectedCookies) { it.key }
        }
        render()
    }

    private fun showStorage(storage: OriginStorageEntry) {
        cookieDialogs?.storage(storage) { delete(listOf(storage), emptyList()) }
    }

    private fun showCookie(cookie: CookieItem) {
        val ui = cookieDialogs ?: return
        ui.cookie(cookie.view,
            edit = { ui.edit(cookie.view) { draft -> saveCookies(listOf(draft), R.string.site_data_cookie_saved) } },
            delete = { delete(emptyList(), listOf(cookie)) })
    }

    private fun addCookies() {
        val host = addresses.firstOrNull { it.host == site }?.host ?: site
        cookieDialogs?.add(host) { drafts ->
            saveCookies(drafts, null)
        }
    }

    private fun saveCookies(drafts: List<CookieDraft>, savedMessage: Int?) {
        val owner = view ?: return
        if (drafts.isEmpty() || clearing) return
        clearing = true
        render()
        val manager = CookieManager.getInstance()
        var remaining = drafts.size
        var accepted = 0
        drafts.forEach { draft ->
            manager.setCookie(draft.url, SiteCookieCodec.setCookieHeader(draft)) { ok ->
                if (ok) accepted++
                if (--remaining == 0) {
                    manager.flush()
                    if (view !== owner) return@setCookie
                    clearing = false
                    reload {
                        val text = when {
                            accepted == 0 -> getString(R.string.site_data_operation_failed)
                            savedMessage != null -> getString(savedMessage)
                            else -> getString(R.string.site_data_import_result, accepted)
                        }
                        BrowserMessages.show(window, text)
                    }
                }
            }
        }
    }

    private fun confirmDeleteSelected() {
        if (clearing || loading || selectionCount == 0) return
        val origins = storages.filter { it.address.origin in selectedOrigins }
        val chosen = cookies.filter { it.key in selectedCookies }
        dialogs?.show(BrowserDialog(window, getString(R.string.site_data_delete_count, origins.size + chosen.size),
            getString(R.string.site_data_delete_selected_message))
            .positive(getString(R.string.site_data_delete)) { delete(origins, chosen); true }
            .negative())
    }

    private fun delete(originsToDelete: List<OriginStorageEntry>, cookiesToDelete: List<CookieItem>) {
        val owner = view ?: return
        if (clearing || loading) return
        val originKeys = originsToDelete.mapTo(mutableSetOf()) { it.address.origin }
        val cookieKeys = cookiesToDelete.mapTo(mutableSetOf()) { it.key }
        val totalSelected = originKeys.size + cookieKeys.size
        if (totalSelected == 0) return

        clearing = true
        render()

        fun finishDeletion() {
            if (view !== owner) return
            clearing = false
            selectedOrigins.removeAll(originKeys)
            selectedCookies.removeAll(cookieKeys)
            reload {
                val remainingOrigins = storages.count { it.address.origin in originKeys }
                val remainingCookies = cookies.count { it.key in cookieKeys }
                val removed = (totalSelected - remainingOrigins - remainingCookies).coerceAtLeast(0)
                if (selecting && selectionCount == 0) finishSelection()
                val text = if (originKeys.isEmpty()) {
                    getString(R.string.site_data_cookie_result, removed, cookieKeys.size)
                } else {
                    getString(R.string.site_data_delete_result, removed, totalSelected)
                }
                BrowserMessages.show(window, text)
            }
        }

        fun deleteCookiesStep() {
            val pending = ArrayDeque(cookiesToDelete.groupBy { it.targetUrl }.entries)
            fun deleteNextGroup() {
                while (pending.isNotEmpty()) {
                    val group = pending.removeFirst()
                    val headers = group.value.flatMap { it.expiryHeaders }.distinct()
                    try {
                        SiteCookies.expireHeaders(group.key, headers, ::deleteNextGroup)
                        return
                    } catch (_: RuntimeException) {
                        // Reloading reflects any cookie that could not be removed.
                    }
                }
                finishDeletion()
            }
            deleteNextGroup()
        }

        if (originsToDelete.isNotEmpty()) {
            store.deleteOrigins(originsToDelete) {
                if (cookiesToDelete.isNotEmpty()) deleteCookiesStep() else finishDeletion()
            }
        } else {
            deleteCookiesStep()
        }
    }

    private fun confirmClearSite() {
        if (clearing || loading || !store.canClearSite) return
        dialogs?.show(BrowserDialog(window, getString(R.string.site_data_clear_site),
            getString(R.string.site_data_clear_site_message, site))
            .positive(getString(R.string.site_data_clear)) { clearSite(); true }
            .negative(getString(android.R.string.cancel)))
    }

    private fun clearSite() {
        val owner = view ?: return
        clearing = true
        render()
        runCatching {
            store.clearSite(site) {
                if (view === owner) {
                    clearing = false
                    BrowserMessages.show(window, R.string.site_data_site_cleared)
                    closePage()
                }
            }
        }.onFailure {
            clearing = false
            render()
            BrowserMessages.show(window, R.string.site_data_operation_failed)
        }
    }

    internal override fun consumeBack(): Boolean {
        if (clearing) return true
        if (!selecting) return false
        finishSelection()
        return true
    }

    internal override fun canNavigateBack() = !clearing && !selecting && super.canNavigateBack()

    override fun onDestroyView() {
        request++
        jobs?.close(); jobs = null
        dialogs?.dispose(); dialogs = null
        cookieDialogs = null
        list?.apply { dispose(); adapter = null }
        list = null
        adapter = null
        footer = null
        titleView = null
        modeAction = null
        storages = emptyList()
        cookies = emptyList()
        selectedOrigins.clear()
        selectedCookies.clear()
        selecting = false
        clearing = false
        super.onDestroyView()
    }

    internal companion object {
        private const val SITE = "site"
        private const val ADDRESSES = "addresses"
        private const val DESTRUCTIVE = 0xFFD64146.toInt()

        fun arguments(entry: SiteDataEntry) = Bundle().apply {
            putString(SITE, entry.site)
            putStringArrayList(ADDRESSES, ArrayList(entry.addresses.map(SiteDataAddress::url)))
        }
    }
}
