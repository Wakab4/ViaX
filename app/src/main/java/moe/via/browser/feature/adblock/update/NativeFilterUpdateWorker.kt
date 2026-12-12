package moe.via.browser.feature.adblock.update

import moe.via.browser.feature.adblock.FilterSubscription
import moe.via.browser.feature.adblock.data.FilterProvenance
import android.content.Context

internal object NativeFilterUpdateWorker {
    fun update(context: Context, item: FilterSubscription): Boolean {
        val provenance = FilterProvenance(context)
        val url = item.url
        val digest = NativeFilterDownload.download(url, item.filePath, provenance.provider(url)) ?: return false
        if (item.url != url) return false
        provenance.received(url, digest)
        NativeFilterMetadata.read(item)
        return true
    }
}
