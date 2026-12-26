package net.thunderbird.mailguard

/** Heuristics for spotting tracking pixels and known analytics/email-tracking hosts. */
object TrackerDetector {
    private val TRACKER_HOST_FRAGMENTS = listOf(
        "google-analytics.com", "googletagmanager.com", "doubleclick.net", "googleadservices.com",
        "list-manage.com", "mailchimp.com", "mandrillapp.com", "sendgrid.net", "sendgrid.com",
        "hubspot.com", "hubspotlinks.com", "hs-analytics.net", "mailgun.org", "mailgun.net",
        "constantcontact.com", "ctctcdn.com", "salesforce.com", "exct.net", "pardot.com",
        "marketo.com", "mktoweb.com", "eloqua.com", "en25.com", "brightcove.com", "braze.com",
        "appboycdn.com", "iterable.com", "customeriomail.com", "sparkpostmail.com", "amazonses.com",
        "awstrack.me", "rs6.net", "batch.com", "klaviyo.com", "icptrack.com", "createsend.com",
        "bkrtx.com", "bluekai.com", "adsrvr.org", "criteo.com", "taboola.com", "outbrain.com",
        "scorecardresearch.com", "quantserve.com", "chartbeat.net", "newrelic.com", "bugsnag.com",
        "adjust.com", "appsflyer.com", "branch.io", "kochava.com", "yandex.ru", "top-fwz1.mail.ru",
        "facebook.com/tr", "fbcdn.net/tr", "linkedin.com/li/track", "t.co/", "twitter.com/i/", "cnzz.com", "umeng.com",
    )

    private val TRACKER_PATH_KEYWORDS = listOf(
        "/open", "/track", "/pixel", "/beacon", "/click", "/wf/open", "/o/", "/e/", "open.aspx",
        "track.aspx", "pixel.gif", "spacer.gif", "1x1.gif", "transparent.gif", "blank.gif",
    )

    fun isKnownTrackerUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (TRACKER_HOST_FRAGMENTS.any { lower.contains(it) }) return true
        val path = lower.substringAfter("://", lower)
        return TRACKER_PATH_KEYWORDS.any { path.contains(it) }
    }

    /**
     * Detects likely invisible tracking pixels by declared dimensions or inline style.
     * Note: a visible 1x1 image could theoretically also be intentional; this is a heuristic.
     */
    fun isTrackingPixel(
        width: Int?,
        height: Int?,
        style: String?,
        url: String?,
    ): Boolean {
        if (width != null && height != null && width <= 1 && height <= 1) return true
        if (width != null && height == null && width <= 1 && url != null && looksLikeImage(url)) return true
        if (height != null && width == null && height <= 1 && url != null && looksLikeImage(url)) return true
        if (style != null) {
            val compact = style.lowercase().replace(" ", "")
            if (compact.contains("display:none") && url != null) return true
            if (compact.contains("visibility:hidden") && url != null) return true
            if (compact.contains("width:1px") && compact.contains("height:1px")) return true
            if (compact.contains("width:0") || compact.contains("height:0")) return true
            if (compact.contains("opacity:0")) return true
        }
        return false
    }

    private fun looksLikeImage(url: String): Boolean {
        val lower = url.lowercase().substringBefore('?')
        return lower.endsWith(".gif") || lower.endsWith(".png") || lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") || lower.endsWith(".webp") || lower.endsWith(".bmp")
    }
}