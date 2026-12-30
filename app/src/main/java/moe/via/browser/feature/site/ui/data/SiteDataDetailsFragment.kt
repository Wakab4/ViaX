package moe.via.browser.feature.site.ui.data

import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import moe.via.browser.R
import moe.via.browser.feature.pageinfo.SiteCookies
import moe.via.browser.feature.settings.SettingsItem
import moe.via.browser.feature.settings.pages.SettingsRecordPage
import moe.via.browser.feature.settings.ui.SettingsRowAdapter
import moe.via.browser.feature.site.data.OriginStorageEntry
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
        val name: String,
        val displayDomain: String,
        val path: String,
        val httpOnly: Boolean,
        val partitioned: Boolean,
        val bytes: Long,
        val expiryHeaders: List<String>,
    )

    private data class LoadedDetails(
        val storages: List<OriginStorageEntry>,
        val cookies: List<CookieItem>,
    )

    private data class Content(
        val list: NativeRecyclerView,
        val adapter: SettingsRowAdapter,
        val deleteAction: TextView,
        val clearAction: TextView,
    )

    private val window get() = requireActivity() as ThemedActivity
    private val site by lazy { requireNotNull(requireArguments().getString(SITE)) }
    private val addresses by lazy {
        requireArguments().getStringArrayList(ADDRESSES).orEmpty()
            .mapNotNull { SiteDataAddress.parse(it) }.filter { it.site == site }
    }
    private lateinit var store: SiteDataStore
    private var content: Content? = null
    private var dialogs: DialogScope? = null
    private var jobs: NativeViewJobs? = null
    private var storages = emptyList<OriginStorageEntry>()
    private var cookies = emptyList<CookieItem>()
    private val selectedOrigins = linkedSetOf<String>()
    private val selectedCookies = linkedSetOf<CookieKey>()
    private var request = 0L
    private var loading = true
    private var loadFailed = false
    private var clearing = false

    override fun createPage(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val activity = window
        store = SiteDataStore(activity)
        dialogs = DialogScope()
        val page = PageScaffold(activity, site, ::closePage, appliesWindowInsets)
        val delete = page.toolbar.addTextAction(getString(R.string.site_data_delete_selected)) { deleteSelected() }
        val adapter = SettingsRowAdapter(activity, ::render)
        val list = NativeRecyclerView(activity).apply {
            id = R.id.settings_page_list
            layoutManager = LinearLayoutManager(activity)
            itemAnimator = null
            clipToPadding = false
            this.adapter = adapter
            NativeRecyclerEdgeEffect.install(this)
        }
        val clear = NativeTypography.text(activity).apply {
            setText(R.string.site_data_clear_site)
            textSize = 14f
            setTextColor(0xFFD64146.toInt())
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
            background = activity.touchFeedback()
            setOnClickListener { confirmClearSite() }
        }
        val footer = DividerLayout(activity, atBottom = false).apply {
            addView(clear, LinearLayout.LayoutParams(-1, -2))
            visibility = if (store.canClearSite) View.VISIBLE else View.GONE
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(footer, LinearLayout.LayoutParams(-1, -2))
        }
        content = Content(list, adapter, delete, clear)
        NativeToolbarTap.bind(page.toolbar) { list.smoothScrollToPosition(0) }
        page.showContent(body, bottomInsets = if (store.canClearSite) footer else list)
        return page.root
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
            merged[exactKey] = CookieItem(
                key = exactKey,
                targetUrl = targetUrl,
                name = stored.name,
                displayDomain = stored.hostKey.ifEmpty { stored.host },
                path = stored.path,
                httpOnly = stored.httpOnly || live?.second?.httpOnly == true,
                partitioned = stored.partitioned || live?.second?.partitioned == true,
                bytes = stored.bytes,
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
            merged[key] = CookieItem(
                key = key,
                targetUrl = url,
                name = entry.name,
                displayDomain = entry.domain,
                path = entry.path,
                httpOnly = entry.httpOnly,
                partitioned = entry.partitioned,
                bytes = 0L,
                expiryHeaders = listOf(entry.expiry),
            )
        }

        if (!detailsSupported && merged.isEmpty()) {
            for (url in probeUrls) {
                val host = SiteDataAddress.parse(url)?.host ?: continue
                for (name in SiteCookies.names(url)) {
                    val key = CookieKey(name, host.lowercase(), false, "/", false)
                    if (key !in merged) {
                        merged[key] = CookieItem(
                            key = key,
                            targetUrl = url,
                            name = name,
                            displayDomain = host,
                            path = "/",
                            httpOnly = false,
                            partitioned = false,
                            bytes = 0L,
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
        }

        return merged.values.sortedWith(compareBy<CookieItem>({ it.displayDomain.trimStart('.') }, { it.name }, { it.path }))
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
        val page = content ?: return
        val editable = !loading && !loadFailed && !clearing
        val hasDeletableItems = storages.isNotEmpty() || cookies.isNotEmpty()
        page.deleteAction.apply {
            visibility = if (hasDeletableItems) View.VISIBLE else View.GONE
            isEnabled = editable && (selectedOrigins.isNotEmpty() || selectedCookies.isNotEmpty())
            alpha = if (isEnabled) 1f else .45f
        }
        page.clearAction.isEnabled = !clearing && !loading
        page.clearAction.alpha = if (page.clearAction.isEnabled) 1f else .45f
        page.adapter.submit(buildList {
            add(SettingsItem.section(getString(R.string.site_data_storage)))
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
                add(SettingsItem.toggle(
                    1_000 + index,
                    origin,
                    origin in selectedOrigins,
                    formatStorageSummary(storage),
                    enabled = editable,
                    updateCheckOnClick = false,
                ) { checked ->
                    if (checked) selectedOrigins.add(origin) else selectedOrigins.remove(origin)
                })
            }

            add(SettingsItem.section(getString(R.string.site_data_cookies)))
            val cookieStatus = when {
                clearing -> null
                loadFailed -> R.string.site_data_cookies_load_failed
                loading && cookies.isEmpty() -> R.string.site_data_cookies_loading
                cookies.isEmpty() -> R.string.site_data_no_cookies
                else -> null
            }
            cookieStatus?.let { add(message(20_000 + it.and(0xFFF), it)) }
            cookies.forEachIndexed { index, cookie ->
                val name = cookie.name.ifEmpty { getString(R.string.site_data_unnamed_cookie) }
                val summary = buildString {
                    append(cookie.displayDomain).append(cookie.path)
                    if (cookie.httpOnly) append(" · HttpOnly")
                    if (cookie.partitioned) append(" · ").append(getString(R.string.site_data_partitioned_cookie))
                    if (cookie.bytes > 0L) append(" · ").append(formatSize(cookie.bytes))
                }
                add(SettingsItem.toggle(
                    2_000 + index,
                    name,
                    cookie.key in selectedCookies,
                    summary,
                    enabled = editable,
                    updateCheckOnClick = false,
                ) { checked ->
                    if (checked) selectedCookies.add(cookie.key) else selectedCookies.remove(cookie.key)
                })
            }
            if (!store.canClearSite) add(message(30_001, R.string.site_data_site_clear_unavailable))
        })
    }

    private fun formatStorageSummary(storage: OriginStorageEntry): String {
        val total = formatSize(storage.bytes)
        val parts = buildList {
            if (storage.indexedDbBytes > 0) add(R.string.site_data_storage_indexeddb to storage.indexedDbBytes)
            if (storage.cacheStorageBytes > 0) add(R.string.site_data_storage_cache to storage.cacheStorageBytes)
            if (storage.fileSystemBytes > 0) add(R.string.site_data_storage_filesystem to storage.fileSystemBytes)
            if (storage.otherBytes > 0) add(R.string.site_data_storage_service_worker to storage.otherBytes)
        }
        return when {
            parts.isEmpty() -> total
            parts.size == 1 -> "$total · ${getString(parts[0].first)}"
            else -> "$total · " + parts.joinToString(" · ") { (label, bytes) -> "${getString(label)} ${formatSize(bytes)}" }
        }
    }

    private fun formatSize(bytes: Long) = Formatter.formatShortFileSize(requireContext(), bytes)

    private fun message(id: Int, resource: Int) = SettingsItem.content(id, resource) {
        NativeSettingViews.label(window, detail = true).apply {
            setText(resource)
            setPaddingRelative(dp(16), dp(8), dp(16), dp(12))
        }
    }

    private fun deleteSelected() {
        val owner = view ?: return
        if (clearing || loading || (selectedOrigins.isEmpty() && selectedCookies.isEmpty())) return
        val originKeys = selectedOrigins.toSet()
        val cookieKeys = selectedCookies.toSet()
        val originsToDelete = storages.filter { it.address.origin in originKeys }
        val cookiesToDelete = cookies.filter { it.key in cookieKeys }
        val totalSelected = originsToDelete.size + cookiesToDelete.size
        if (totalSelected == 0) return

        clearing = true
        render()

        fun finishDeletion() {
            if (view !== owner) return
            clearing = false
            selectedOrigins.clear()
            selectedCookies.clear()
            reload {
                val remainingOrigins = storages.count { it.address.origin in originKeys }
                val remainingCookies = cookies.count { it.key in cookieKeys }
                val removed = (totalSelected - remainingOrigins - remainingCookies).coerceAtLeast(0)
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

    internal override fun consumeBack() = clearing

    internal override fun canNavigateBack() = !clearing && super.canNavigateBack()

    override fun onDestroyView() {
        request++
        jobs?.close(); jobs = null
        dialogs?.dispose(); dialogs = null
        content?.list?.apply { dispose(); adapter = null }
        content = null
        storages = emptyList()
        cookies = emptyList()
        selectedOrigins.clear()
        selectedCookies.clear()
        clearing = false
        super.onDestroyView()
    }

    internal companion object {
        private const val SITE = "site"
        private const val ADDRESSES = "addresses"

        fun arguments(entry: SiteDataEntry) = Bundle().apply {
            putString(SITE, entry.site)
            putStringArrayList(ADDRESSES, ArrayList(entry.addresses.map(SiteDataAddress::url)))
        }
    }
}
