package net.thunderbird.mailguard

/** Limits applied while sanitizing CSS coming from an email. */
data class CssPolicy(
    val allowPositionFixed: Boolean = false,
    val allowPositionSticky: Boolean = false,
    val allowAbsolutePosition: Boolean = true,
    val allowRemoteUrls: Boolean = false,
    val allowFontFace: Boolean = false,
    val maxZIndex: Int = 10,
)

data class CssSanitizeResult(
    val css: String,
    val removedRules: List<String> = emptyList(),
    val removedDeclarations: List<String> = emptyList(),
)

/**
 * CSS sandbox: does not merely strip `<style>`; it parses CSS blocks and declarations and neutralizes
 * properties that can hijack layout, leak data through remote requests or be used for fingerprinting.
 */
object CssSanitizer {
    private val DANGEROUS_PROPERTIES = setOf(
        "behavior",
        "-moz-binding",
        "-webkit-binding",
        "binding",
    )

    fun sanitizeStyleSheet(css: String, policy: CssPolicy = CssPolicy()): CssSanitizeResult {
        val removedRules = ArrayList<String>()
        val removedDeclarations = ArrayList<String>()
        val cleaned = stripComments(css)
        val out = processRules(cleaned, policy, removedRules, removedDeclarations, topLevel = true)
        return CssSanitizeResult(out.trim(), removedRules, removedDeclarations)
    }

    fun sanitizeInlineStyle(style: String, policy: CssPolicy = CssPolicy()): CssSanitizeResult {
        val removed = ArrayList<String>()
        val cleaned = sanitizeDeclarationList(stripComments(style), policy, removed)
        return CssSanitizeResult(cleaned, removedDeclarations = removed)
    }

    private fun stripComments(css: String): String = css.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")

    private fun processRules(
        css: String,
        policy: CssPolicy,
        removedRules: MutableList<String>,
        removedDeclarations: MutableList<String>,
        topLevel: Boolean,
    ): String {
        val sb = StringBuilder()
        var i = 0
        while (i < css.length) {
            while (i < css.length && css[i].isWhitespace()) i++
            if (i >= css.length) break
            if (css[i] == '@') {
                val atStart = i
                val preludeEnd = findAtRuleEnd(css, i)
                val prelude = css.substring(atStart, preludeEnd).trim()
                val lower = prelude.lowercase()
                if (css.getOrNull(preludeEnd) == ';' || preludeEnd >= css.length) {
                    // Statement at-rule such as @import or @charset.
                    if (lower.startsWith("@import") || lower.startsWith("@namespace")) {
                        removedRules.add(prelude)
                    } else {
                        sb.append(prelude).append(';')
                    }
                    i = preludeEnd + 1
                    continue
                }
                val blockOpen = css.indexOf('{', preludeEnd)
                if (blockOpen < 0) break
                val blockClose = findMatchingBrace(css, blockOpen)
                if (blockClose < 0) break
                val inner = css.substring(blockOpen + 1, blockClose)
                when {
                    lower.startsWith("@font-face") -> {
                        if (policy.allowFontFace) sb.append(prelude).append('{').append(inner).append('}')
                        else removedRules.add(prelude)
                    }
                    lower.startsWith("@keyframes") || lower.startsWith("@-webkit-keyframes") -> {
                        // Keyframes contain declarations; sanitize their bodies too.
                        val cleaned = processRules(inner, policy, removedRules, removedDeclarations, topLevel = false)
                        sb.append(prelude).append('{').append(cleaned).append('}')
                    }
                    lower.startsWith("@media") || lower.startsWith("@supports") || lower.startsWith("@container") -> {
                        val cleaned = processRules(inner, policy, removedRules, removedDeclarations, topLevel = false)
                        sb.append(prelude).append('{').append(cleaned).append('}')
                    }
                    else -> {
                        removedRules.add(prelude)
                    }
                }
                i = blockClose + 1
            } else {
                val blockOpen = css.indexOf('{', i)
                if (blockOpen < 0) break
                val blockClose = findMatchingBrace(css, blockOpen)
                if (blockClose < 0) break
                val selector = css.substring(i, blockOpen).trim()
                val inner = css.substring(blockOpen + 1, blockClose)
                val sanitized = sanitizeDeclarationList(inner, policy, removedDeclarations)
                if (selector.isNotEmpty() && sanitized.isNotBlank()) {
                    sb.append(selector).append('{').append(sanitized).append('}')
                }
                i = blockClose + 1
            }
        }
        return sb.toString()
    }

    private fun findAtRuleEnd(css: String, start: Int): Int {
        var i = start
        var quote: Char? = null
        while (i < css.length) {
            val c = css[i]
            if (quote != null) {
                if (c == '\\') i++ else if (c == quote) quote = null
            } else {
                when (c) {
                    '"', '\'' -> quote = c
                    ';', '{' -> return i
                }
            }
            i++
        }
        return css.length
    }

    private fun findMatchingBrace(css: String, open: Int): Int {
        var depth = 0
        var i = open
        var quote: Char? = null
        while (i < css.length) {
            val c = css[i]
            if (quote != null) {
                if (c == '\\') i++ else if (c == quote) quote = null
            } else {
                when (c) {
                    '"', '\'' -> quote = c
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return -1
    }

    private fun sanitizeDeclarationList(
        block: String,
        policy: CssPolicy,
        removed: MutableList<String>,
    ): String {
        val sb = StringBuilder()
        for (declaration in splitDeclarations(block)) {
            val trimmed = declaration.trim()
            if (trimmed.isEmpty()) continue
            val colon = trimmed.indexOf(':')
            if (colon <= 0) continue
            val property = trimmed.substring(0, colon).trim().lowercase()
            val value = trimmed.substring(colon + 1).trim()
            val safe = sanitizeDeclaration(property, value, policy)
            if (safe == null) {
                removed.add(trimmed)
            } else {
                if (sb.isNotEmpty()) sb.append(';')
                sb.append(property).append(':').append(safe)
            }
        }
        return sb.toString()
    }

    private fun sanitizeDeclaration(property: String, value: String, policy: CssPolicy): String? {
        val lowerValue = value.lowercase()
        if (property in DANGEROUS_PROPERTIES) return null
        if (lowerValue.contains("expression(")) return null
        if (lowerValue.contains("javascript:")) return null
        if (lowerValue.contains("vbscript:")) return null
        if (property.startsWith("--") && containsRemoteUrl(lowerValue)) return null
        if (containsRemoteUrl(lowerValue) && !policy.allowRemoteUrls) return null
        if (lowerValue.contains("url(") && !isLocalDataUrlAllowed(lowerValue) && !policy.allowRemoteUrls) return null
        if (lowerValue.contains("@import")) return null
        when (property) {
            "position" -> {
                if (lowerValue == "fixed" && !policy.allowPositionFixed) return null
                if (lowerValue == "sticky" || lowerValue == "-webkit-sticky") {
                    if (!policy.allowPositionSticky) return null
                }
                if (lowerValue == "absolute" && !policy.allowAbsolutePosition) return null
            }
            "z-index" -> {
                val parsed = lowerValue.removeSuffix("!important").trim().toIntOrNull()
                if (parsed != null) {
                    if (parsed > policy.maxZIndex) return policy.maxZIndex.toString()
                    if (parsed < -1) return "-1"
                }
            }
            "content" -> if (lowerValue.contains("url(")) return null
            "filter", "-webkit-filter" -> if (lowerValue.contains("url(")) return null
            "clip-path", "mask", "mask-image", "-webkit-mask-image" -> if (lowerValue.contains("url(")) return null
        }
        return value
    }

    private fun containsRemoteUrl(value: String): Boolean {
        if (!value.contains("url(")) return false
        return Regex("url\\(\\s*['\"]?(https?:)?//", RegexOption.IGNORE_CASE).containsMatchIn(value)
    }

    private fun isLocalDataUrlAllowed(value: String): Boolean {
        val urls = Regex("url\\(\\s*['\"]?([^'\")]+)").findAll(value).map { it.groupValues[1].trim() }.toList()
        if (urls.isEmpty()) return true
        val allowedPrefixes = listOf("data:image/png", "data:image/jpeg", "data:image/gif", "data:image/webp")
        return urls.all { url -> allowedPrefixes.any { url.startsWith(it, ignoreCase = true) } }
    }

    private fun splitDeclarations(block: String): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        var depth = 0
        var quote: Char? = null
        var i = 0
        while (i < block.length) {
            val c = block[i]
            if (quote != null) {
                current.append(c)
                if (c == '\\' && i + 1 < block.length) {
                    current.append(block[i + 1])
                    i++
                } else if (c == quote) {
                    quote = null
                }
            } else {
                when (c) {
                    '"', '\'' -> {
                        quote = c
                        current.append(c)
                    }
                    '(' -> {
                        depth++
                        current.append(c)
                    }
                    ')' -> {
                        if (depth > 0) depth--
                        current.append(c)
                    }
                    ';' -> if (depth == 0) {
                        result.add(current.toString())
                        current.clear()
                    } else {
                        current.append(c)
                    }
                    else -> current.append(c)
                }
            }
            i++
        }
        if (current.isNotBlank()) result.add(current.toString())
        return result
    }
}