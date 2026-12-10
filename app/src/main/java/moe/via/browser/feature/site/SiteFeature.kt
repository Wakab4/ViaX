package moe.via.browser.feature.site

object SiteDecision {
    const val ALLOW = 1
    const val DENY = 2
    const val ASK = 3
    const val WIFI = 4
}

enum class SiteFeature(val default: Int, val singleSite: Boolean = true) {
    FONT_SIZE(100),
    USER_AGENT(0),
    DESKTOP(SiteDecision.DENY),
    IMAGES(SiteDecision.ALLOW),
    JAVASCRIPT(SiteDecision.ALLOW),
    COOKIES(SiteDecision.ALLOW, false),
    THIRD_PARTY_COOKIES(SiteDecision.ALLOW, false),
    POPUPS(SiteDecision.ALLOW, false),
    ADBLOCK(SiteDecision.ALLOW),
    INCOGNITO(SiteDecision.DENY),
    MICROPHONE(SiteDecision.ASK),
    CAMERA(SiteDecision.ASK),
    CLIPBOARD(SiteDecision.ALLOW),
    OPEN_APPS(SiteDecision.ASK),
    REDIRECTS(SiteDecision.ALLOW),
    LOCATION(SiteDecision.DENY),
    VIBRATION(SiteDecision.DENY, false),
    BACK_CACHE(SiteDecision.ALLOW);


}

data class SiteConfiguration(val domain: String, val enabled: Boolean, val values: Map<SiteFeature, Int>, val customUserAgent: String? = null,
    val native: moe.via.browser.feature.site.data.NativeSiteConfig? = null)
