package moe.via.browser.browser.ui.contextmenu

import android.content.Context
import moe.via.browser.R
import moe.via.browser.ui.dialog.DialogAnchor

data class ContextMenuPageState(
    val enabled: Boolean = true,
    val customTab: Boolean = false,
    val javaScriptEnabled: Boolean = true,
    val adBlockingEnabled: Boolean = true,
    /** u9.d kind: -1 ordinary; generated bookmark/history/about/catalog/saved/folder/blank pages retain their kinds. */
    val internalKind: Int = -1,
)

internal data class ContextMenuTarget(
    val pageUrl: String,
    val pageTitle: String,
    val link: String?,
    val image: String?,
    val linkText: String?,
    val point: DialogAnchor,
    val state: ContextMenuPageState,
)

internal enum class PageContextAction(
    val nativeId: Int,
    private val labelResource: Int,
    val iconResource: Int,
    val destructive: Boolean = false,
) {
    BACKGROUND(0, R.string.ref_library_open_background, R.drawable.ref_action_background),
    NEW_TAB(1, R.string.ref_library_open_new_tab, R.drawable.ref_action_new_tab),
    IMAGE(2, R.string.settings_context_view_image, R.drawable.ref_action_view_image),
    COPY_LINK(3, R.string.ref_closed_tabs_copy_link, R.drawable.ref_action_link),
    SAVE_IMAGE(6, R.string.settings_context_save_image, R.drawable.ref_action_save_image),
    IMAGE_SEARCH(7, R.string.settings_context_image_search, R.drawable.ref_action_search),
    IMAGE_MODE(8, R.string.settings_context_image_mode, R.drawable.ref_ic_menu_image_mode),
    EDIT_BOOKMARK(9, R.string.ref_bookmark_context_edit, R.drawable.ref_skin_edit),
    ADD_BOOKMARK_FAVORITE(10, R.string.ref_bookmark_context_add_favorite, R.drawable.ref_skin_add_to_homepage),
    DELETE_BOOKMARK(11, R.string.ref_generated_history_context_delete, R.drawable.ref_ic_menu_delete, destructive = true),
    EDIT_BOOKMARK_FOLDER(12, R.string.ref_bookmark_context_edit, R.drawable.ref_skin_edit),
    DELETE_BOOKMARK_FOLDER(13, R.string.ref_generated_history_context_delete, R.drawable.ref_ic_menu_delete, destructive = true),
    EDIT_FAVORITE(14, R.string.ref_bookmark_context_edit, R.drawable.ref_skin_edit),
    DELETE_FAVORITE(15, R.string.ref_generated_history_context_delete, R.drawable.ref_ic_menu_delete, destructive = true),
    DELETE_HISTORY(16, R.string.ref_generated_history_context_delete, R.drawable.ref_ic_menu_delete, destructive = true),
    CLEAR_HISTORY(17, R.string.ref_generated_history_context_clear, R.drawable.ref_action_close_all, destructive = true),
    DELETE_SAVED_PAGE(18, R.string.ref_generated_history_context_delete, R.drawable.ref_ic_menu_delete, destructive = true),
    INFO(22, R.string.settings_context_page_info, R.drawable.ic_settings_about),
    MARK_AD(23, R.string.ref_menu_mark_ad, R.drawable.ref_ic_menu_adblock),
    COPY_TEXT(29, R.string.settings_context_copy_link_text, R.drawable.ref_action_copy),
    SHARE_LINK(31, R.string.ref_menu_share, R.drawable.ref_ic_menu_share),
    SORT_FAVORITES(32, R.string.ref_favorite_context_sort, R.drawable.ref_skin_reorder),
    SHARE_IMAGE(33, R.string.settings_context_share_image, R.drawable.ref_action_share_image),
    SCAN_IMAGE(34, R.string.ref_menu_scan, R.drawable.ref_ic_menu_scan),
    FREE_COPY(35, R.string.settings_context_free_copy, R.drawable.ref_action_free_copy),
    MORE(36, R.string.settings_context_more, R.drawable.ref_skin_overflow_circle),
    CUSTOMIZE(37, R.string.ref_menu_customize, R.drawable.ref_ic_menu_customize_menu),
    DOWNLOAD_IMAGE(38, R.string.settings_context_download_image, R.drawable.ref_action_download),
    COPY_IMAGE(39, R.string.settings_context_copy_image, R.drawable.ref_action_copy_image);

    fun label(context: Context) = context.getString(labelResource)
}
