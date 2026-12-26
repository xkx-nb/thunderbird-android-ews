package net.thunderbird.mailguard

/** Text translation hook. Implement with an on-device NMT model (e.g. ONNX/ML Kit) for real quality. */
fun interface TranslationEngine {
    fun translate(text: String, sourceLanguage: String, targetLanguage: String): String
}

/**
 * Offline phrase/word table translator. It is a deterministic fallback that runs fully on-device with
 * no model files: it is enough for short common phrases but is NOT a neural translator.
 */
class OfflinePhraseTranslator(
    private val zhToEn: Map<String, String> = DEFAULT_ZH_EN,
    private val enToZh: Map<String, String> = DEFAULT_EN_ZH,
) : TranslationEngine {
    override fun translate(text: String, sourceLanguage: String, targetLanguage: String): String {
        val source = sourceLanguage.lowercase()
        val target = targetLanguage.lowercase()
        if (source == target) return text
        if (source.startsWith("zh") && target.startsWith("en")) return translateZhToEn(text)
        if (source.startsWith("en") && target.startsWith("zh")) return translateEnToZh(text)
        return text
    }

    private fun translateZhToEn(text: String): String {
        var result = text
        val phrases = zhToEn.keys.sortedByDescending { it.length }
        for (phrase in phrases) {
            result = result.replace(phrase, zhToEn.getValue(phrase))
        }
        return result
    }

    private fun translateEnToZh(text: String): String {
        var result = text
        val regex = Regex("[A-Za-z][A-Za-z']*|\\s+|[^A-Za-z\\s]+")
        return regex.replace(result) { match ->
            val token = match.value
            val key = token.lowercase()
            when {
                enToZh.containsKey(key) -> enToZh.getValue(key)
                else -> token
            }
        }
    }

    companion object {
        fun detectLanguage(text: String): String {
            var cjk = 0
            var latin = 0
            for (ch in text) {
                if (ch.code in 0x4E00..0x9FFF) cjk++
                else if (ch in 'a'..'z' || ch in 'A'..'Z') latin++
            }
            return if (cjk > latin / 4 && cjk > 0) "zh" else "en"
        }

        val DEFAULT_EN_ZH: Map<String, String> = mapOf(
            "hello" to "你好", "hi" to "你好", "thanks" to "谢谢", "thank" to "感谢", "you" to "你",
            "please" to "请", "email" to "邮件", "message" to "消息", "invoice" to "发票",
            "receipt" to "收据", "payment" to "付款", "order" to "订单", "account" to "账户",
            "password" to "密码", "security" to "安全", "urgent" to "紧急", "meeting" to "会议",
            "tomorrow" to "明天", "today" to "今天", "attachment" to "附件", "regards" to "此致",
            "dear" to "亲爱的", "unsubscribe" to "退订", "sale" to "促销", "free" to "免费",
            "confirm" to "确认", "verify" to "验证", "code" to "验证码", "delivery" to "配送",
            "check" to "查看", "see" to "查看", "body" to "正文", "subject" to "主题", "contact" to "联系", "help" to "帮助",
        )

        val DEFAULT_ZH_EN: Map<String, String> = mapOf(
            "你好" to "Hello", "您好" to "Hello", "谢谢" to "Thank you", "感谢" to "Thanks",
            "请" to "Please", "邮件" to "email", "发票" to "invoice", "收据" to "receipt",
            "付款" to "payment", "订单" to "order", "账户" to "account", "密码" to "password",
            "安全" to "security", "紧急" to "urgent", "会议" to "meeting", "明天" to "tomorrow",
            "今天" to "today", "附件" to "attachment", "此致" to "Regards", "退订" to "unsubscribe",
            "促销" to "sale", "免费" to "free", "确认" to "confirm", "验证码" to "verification code",
        )
    }
}

/** Caches translations per (language pair, text) to avoid re-running the model. */
class CachingTranslator(
    private val delegate: TranslationEngine,
    private val maxEntries: Int = 500,
) : TranslationEngine {
    private val cache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > maxEntries
    }

    override fun translate(text: String, sourceLanguage: String, targetLanguage: String): String {
        val key = "$sourceLanguage|$targetLanguage|$text"
        cache[key]?.let { return it }
        val result = delegate.translate(text, sourceLanguage, targetLanguage)
        cache[key] = result
        return result
    }
}