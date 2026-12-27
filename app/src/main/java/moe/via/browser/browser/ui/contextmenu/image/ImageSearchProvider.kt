package moe.via.browser.browser.ui.contextmenu.image

import android.content.Context
import moe.via.browser.R

internal data class ImageSearchProvider(val id: Int, val label: String, val prefix: String) {
    companion object {
        fun available(context: Context) = buildList {
            add(ImageSearchProvider(-100, context.getString(R.string.ui_search_google_lens), "https://lens.google.com/uploadbyurl?url="))
            add(ImageSearchProvider(-101, context.getString(R.string.ui_search_bing), "https://www.bing.com/images/search?view=detailv2&iss=sbi&form=SBIVSP&sbisrc=UrlPaste&q=imgurl:"))
            add(ImageSearchProvider(-102, "TinEye", "https://tineye.com/search/?url="))
            add(ImageSearchProvider(-103, "Yandex", "https://yandex.com/images/touch/search?family=yes&rpt=imageview&url="))
            if (context.resources.configuration.locales[0].country == "CN") {
                add(ImageSearchProvider(-104, context.getString(R.string.settings_image_baidu), "https://graph.baidu.com/details?isfromtusoupc=1&tn=pc&carousel=0&promotion_name=pc_image_shituindex&extUiData%5bisLogoShow%5d=1&image="))
                add(ImageSearchProvider(-105, context.getString(R.string.settings_image_qihu), "https://st.so.com/r?img_url="))
            }
            add(ImageSearchProvider(-106, "SauceNAO", "https://saucenao.com/search.php?db=999&url="))
            add(ImageSearchProvider(-107, "IQDB", "https://iqdb.org/?url="))
            add(ImageSearchProvider(-108, "3D IQDB", "https://3d.iqdb.org/?url="))
            add(ImageSearchProvider(-109, "WhatAnime", "https://trace.moe/?url="))
            add(ImageSearchProvider(-110, "Ascii2D", "https://ascii2d.net/search/url/"))
        }
    }
}
