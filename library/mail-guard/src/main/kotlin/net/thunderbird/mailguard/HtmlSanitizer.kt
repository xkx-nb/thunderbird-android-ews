package net.thunderbird.mailguard

enum class ResourceKind { IMAGE, TRACKING_PIXEL, STYLESHEET, BACKGROUND, MEDIA, SCRIPT, FRAME, FORM, SVG, OTHER }

data class BlockedResource(val url: String, val kind: ResourceKind, val reason: String, val tag: String)

data class SanitizeOptions(
    /** Load remote images / CSS urls immediately. When false everything remote is swapped for a placeholder. */
    val allowRemoteImages: Boolean = false,
    val allowRemoteCss: Boolean = false,
    val allowForms: Boolean = false,
    val allowSvg: Boolean = false,
    val allowDataImages: Boolean = true,
    val stripScripts: Boolean = true,
)

data class SanitizedEmail(
    val html: String,
    val plainText: String,
    val blockedResources: List<BlockedResource>,
    val trackingPixels: List<BlockedResource>,
    val removedElements: List<String>,
    val cssResult: CssSanitizeResult,
    /** Active content (scripts, event handlers) found and neutralized for display. */
    val neutralizedActiveContent: List<String>,
    /** True if anything remote was blocked and the user could choose to load it. */
    val hasRemoteContent: Boolean,
)

/**
 * Email HTML sanitizer for the reading pane.
 * - Blocks active content (`<script>`, `on*` handlers, `javascript:` URLs, frames, SVG, forms).
 * - Blocks tracking pixels and remote resources by default; rewrites them into `data-original-*`
 *   attributes plus a transparent placeholder so the reader can offer "load images for this sender".
 * - Delegates all CSS to [CssSanitizer] for sandboxing.
 */
@Suppress("TooManyFunctions", "LargeClass")
class HtmlSanitizer(
    private val defaultOptions: SanitizeOptions = SanitizeOptions(),
) {
    companion object {
        const val PLACEHOLDER_IMAGE =
            "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"

        private val TAG_REGEX = Regex(
            "<!--.*?-->|<![^>]*>|<\\?.*?\\?>|<(/?)([a-zA-Z][a-zA-Z0-9:-]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val ATTR_REGEX = Regex(
            "([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))",
        )
        private val CSS_URL_REGEX = Regex("url\\(\\s*['\"]?([^'\")]+)['\"]?\\s*\\)", RegexOption.IGNORE_CASE)
        private val STYLE_BLOCK_REGEX = Regex(
            "<style([^>]*)>(.*?)</style>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val DROP_WITH_CONTENT = setOf("script", "iframe", "object", "embed", "applet", "template")
        private val ALWAYS_DROP_TAGS = setOf(
            "link", "meta", "base", "frame", "frameset", "input", "button", "select", "textarea", "option",
            "audio", "video", "source", "track", "canvas", "marquee", "bgsound", "blink", "dialog",
        )
        private val URL_ATTRIBUTES = setOf(
            "href", "src", "action", "formaction", "poster", "background", "lowsrc", "dynsrc", "cite",
        )
    }

    fun sanitize(html: String, options: SanitizeOptions = defaultOptions): SanitizedEmail {
        val blocked = ArrayList<BlockedResource>()
        val pixels = ArrayList<BlockedResource>()
        val removed = ArrayList<String>()
        val neutralized = ArrayList<String>()
        val removedCssRules = ArrayList<String>()
        val removedCssDeclarations = ArrayList<String>()
        val cssPolicy = CssPolicy(allowRemoteUrls = options.allowRemoteCss || options.allowRemoteImages)

        // Pass 1: <style> blocks -> CSS sandbox.
        val cssOut = StringBuilder()
        val working = STYLE_BLOCK_REGEX.replace(html) { match ->
            val result = CssSanitizer.sanitizeStyleSheet(match.groupValues[2], cssPolicy)
            cssOut.append(result.css).append('\n')
            removedCssRules.addAll(result.removedRules)
            removedCssDeclarations.addAll(result.removedDeclarations)
            if (!cssPolicy.allowRemoteUrls) {
                for (urlMatch in CSS_URL_REGEX.findAll(match.value)) {
                    val url = urlMatch.groupValues[1]
                    if (isRemote(url)) {
                        blocked.add(BlockedResource(url, ResourceKind.STYLESHEET, "CSS remote url blocked", "style"))
                    }
                }
            }
            ""
        }

        // Pass 2: walk tags, drop dangerous ones and sanitize attributes.
        val out = StringBuilder()
        var index = 0
        while (index < working.length) {
            val match = TAG_REGEX.find(working, index)
            if (match == null) {
                out.append(working.substring(index))
                break
            }
            out.append(working, index, match.range.first)
            val token = match.value
            index = match.range.last + 1
            if (!token.startsWith("<") || token.startsWith("<!--") || token.startsWith("<!") || token.startsWith("<?")) {
                // Comments / doctype / processing instructions are discarded.
                continue
            }
            val isClosing = match.groupValues[1] == "/"
            val tag = match.groupValues[2].lowercase()
            val rawAttrs = match.groupValues[3]
            val selfClosing = rawAttrs.trimEnd().endsWith("/")

            if (tag == "script" && !isClosing && options.stripScripts) {
                neutralized.add("<script> block")
                index = skipElementContent(working, index, "script")
                removed.add("script")
                continue
            }
            if (tag == "noscript") {
                // Keep the fallback content of <noscript>, only drop the wrapper tags.
                continue
            }
            if (tag in DROP_WITH_CONTENT) {
                if (!isClosing) index = skipElementContent(working, index, tag)
                removed.add(tag)
                continue
            }
            if (tag == "svg" && !options.allowSvg) {
                if (!isClosing) {
                    index = skipElementContent(working, index, "svg")
                    blocked.add(BlockedResource("", ResourceKind.SVG, "inline SVG removed", "svg"))
                }
                removed.add("svg")
                continue
            }
            if (tag in ALWAYS_DROP_TAGS || (tag == "form" && !options.allowForms)) {
                if (tag == "form") blocked.add(BlockedResource("", ResourceKind.FORM, "form removed", "form"))
                removed.add(tag)
                continue
            }
            if (isClosing) {
                out.append("</").append(tag).append('>')
                continue
            }

            val attrs = parseAttributes(rawAttrs).toMap()
            val width = attrs["width"]?.trim()?.removeSuffix("px")?.toIntOrNull()
            val height = attrs["height"]?.trim()?.removeSuffix("px")?.toIntOrNull()
            val originalStyle = attrs["style"]
            val rebuilt = StringBuilder("<").append(tag)

            for ((name, value) in attrs) {
                val lowerName = name.lowercase()
                if (lowerName.startsWith("on")) {
                    neutralized.add("$lowerName attribute on <$tag>")
                    continue
                }
                if (lowerName == "srcdoc" || lowerName == "ping" || lowerName == "xlink:href") {
                    continue
                }
                if (lowerName == "style") {
                    val cssResult = CssSanitizer.sanitizeInlineStyle(value, cssPolicy)
                    cssResult.removedDeclarations.forEach { neutralized.add("CSS: $it") }
                    rebuilt.append(" style=\"").append(escapeAttr(cssResult.css)).append('"')
                    continue
                }
                if (lowerName in URL_ATTRIBUTES || lowerName == "srcset") {
                    val url = if (lowerName == "srcset") {
                        value.substringBefore(',').trim().substringBefore(' ')
                    } else {
                        value.trim()
                    }
                    if (url.isEmpty() || url.startsWith("#")) {
                        rebuilt.append(' ').append(lowerName).append("=\"").append(escapeAttr(value)).append('"')
                        continue
                    }
                    val scheme = urlScheme(url)
                    if (scheme == "javascript" || scheme == "vbscript" ||
                        (scheme == "data" && !isSafeDataImage(url, options))
                    ) {
                        neutralized.add("${lowerName}=\"${url.take(40)}\"")
                        continue
                    }
                    if (!isRemote(url)) {
                        rebuilt.append(' ').append(lowerName).append("=\"").append(escapeAttr(value)).append('"')
                        continue
                    }
                    // Remote resource.
                    val tracking = TrackerDetector.isTrackingPixel(width, height, originalStyle, url) ||
                        TrackerDetector.isKnownTrackerUrl(url)
                    val kind = when {
                        tracking -> ResourceKind.TRACKING_PIXEL
                        lowerName == "background" -> ResourceKind.BACKGROUND
                        else -> ResourceKind.IMAGE
                    }
                    if (options.allowRemoteImages && !tracking) {
                        rebuilt.append(' ').append(lowerName).append("=\"").append(escapeAttr(value)).append('"')
                        rebuilt.append(" data-tfa-remote=\"allowed\"")
                        if (tag == "img") rebuilt.append(" referrerpolicy=\"no-referrer\" loading=\"lazy\"")
                        continue
                    }
                    // Tracking pixels are blocked even when the sender is allowed to load remote images.
                    val entry = BlockedResource(
                        url = url,
                        kind = kind,
                        reason = if (tracking) {
                            "tracking pixel / tracker"
                        } else {
                            "remote content blocked (on-demand loading)"
                        },
                        tag = tag,
                    )
                    blocked.add(entry)
                    if (tracking) pixels.add(entry)
                    if (lowerName == "background") continue
                    if (tag == "img") {
                        rebuilt.append(" src=\"").append(PLACEHOLDER_IMAGE).append("\" data-original-src=\"")
                        rebuilt.append(escapeAttr(url)).append("\" data-blocked=\"true\"")
                        if (tracking) rebuilt.append(" data-tracking-pixel=\"true\"")
                        if (width != null) rebuilt.append(" width=\"").append(width).append('"')
                        if (height != null) rebuilt.append(" height=\"").append(height).append('"')
                    } else {
                        rebuilt.append(' ').append(lowerName).append("=\"").append(escapeAttr(url)).append('"')
                    }
                    continue
                }
                rebuilt.append(' ').append(lowerName).append("=\"").append(escapeAttr(value)).append('"')
            }
            rebuilt.append(if (selfClosing) " />" else ">")
            out.append(rebuilt)
        }
        val body = out.toString()
        val htmlOut = if (cssOut.isNotEmpty()) "<style>$cssOut</style>$body" else body
        return SanitizedEmail(
            html = htmlOut,
            plainText = toPlainText(htmlOut),
            blockedResources = blocked.distinctBy { it.url to it.kind },
            trackingPixels = pixels.distinctBy { it.url },
            removedElements = removed,
            cssResult = CssSanitizeResult(cssOut.toString().trim(), removedCssRules, removedCssDeclarations),
            neutralizedActiveContent = neutralized,
            hasRemoteContent = blocked.isNotEmpty(),
        )
    }

    private fun skipElementContent(html: String, searchFrom: Int, tag: String): Int {
        val close = html.indexOf("</$tag", searchFrom, ignoreCase = true)
        if (close < 0) return html.length
        val gt = html.indexOf('>', close)
        return if (gt < 0) html.length else gt + 1
    }

    private fun parseAttributes(raw: String): List<Pair<String, String>> {
        val result = ArrayList<Pair<String, String>>()
        for (m in ATTR_REGEX.findAll(raw)) {
            val name = m.groupValues[1]
            val value = when {
                m.groupValues[2].isNotEmpty() -> m.groupValues[2]
                m.groupValues[3].isNotEmpty() -> m.groupValues[3]
                m.groupValues[4].isNotEmpty() -> m.groupValues[4]
                else -> ""
            }
            result.add(name to unescapeEntities(value))
        }
        return result
    }

    private fun isRemote(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("//")
    }

    private fun urlScheme(url: String): String {
        val trimmed = url.trim().lowercase()
        val idx = trimmed.indexOf(':')
        if (idx <= 0) return ""
        val before = trimmed.substring(0, idx)
        return if (before.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) before else ""
    }

    private fun isSafeDataImage(url: String, options: SanitizeOptions): Boolean {
        if (!options.allowDataImages) return false
        val lower = url.trim().lowercase()
        if (lower.startsWith("data:image/svg")) return false
        return lower.startsWith("data:image/png") || lower.startsWith("data:image/jpeg") ||
            lower.startsWith("data:image/gif") || lower.startsWith("data:image/webp")
    }

    private fun escapeAttr(value: String): String = value
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun unescapeEntities(value: String): String = value
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    fun toPlainText(html: String): String {
        var text = html
        text = Regex("<style.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(text, " ")
        text = Regex("<head.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(text, " ")
        text = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(text, "\n")
        text = Regex("</(p|div|li|tr|h[1-6])>", RegexOption.IGNORE_CASE).replace(text, "\n")
        text = Regex("<[^>]+>").replace(text, "")
        text = unescapeEntities(unescapeEntities(text))
        text = text.replace('\u00A0', ' ')
        text = text.lines().joinToString("\n") { it.trim() }
        text = text.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n")
        return text.trim()
    }
}