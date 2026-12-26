package net.thunderbird.mailguard

enum class MailTone { URGENT, NEGATIVE, NOTIFICATION, POSITIVE, NEUTRAL }

data class ToneResult(
    val tone: MailTone,
    /** 0..10 how time-critical the text reads. */
    val urgency: Int,
    /** 0..10 how negative the text reads. */
    val negativity: Int,
    /** 0..1 coarse confidence based on how many keyword hits produced the label. */
    val confidence: Double,
    val matchedTerms: List<String>,
)

/**
 * Local lexicon/heuristic tone classifier. Runs in microseconds on-device and needs no model file.
 * It is a lightweight rule-based scorer, not a trained ML model; swap in an on-device model behind
 * this API if higher accuracy is needed.
 */
class SentimentAnalyzer(
    private val urgentWords: List<String> = DEFAULT_URGENT,
    private val negativeWords: List<String> = DEFAULT_NEGATIVE,
    private val notificationWords: List<String> = DEFAULT_NOTIFICATION,
    private val positiveWords: List<String> = DEFAULT_POSITIVE,
) {
    fun analyze(subject: String, body: String): ToneResult {
        val text = (subject + "\n" + body).lowercase()
        val matched = ArrayList<String>()
        val urgentHits = countHits(text, urgentWords, matched)
        val negativeHits = countHits(text, negativeWords, matched)
        val notificationHits = countHits(text, notificationWords, matched)
        val positiveHits = countHits(text, positiveWords, matched)

        val urgency = ((urgentHits * 2 + (if (text.contains("!!")) 1 else 0) + (if (subject.uppercase() == subject && subject.length > 5) 1 else 0))).coerceIn(0, 10)
        val negativity = (negativeHits * 2).coerceIn(0, 10)

        val tone = when {
            urgency >= 4 && urgentHits >= 1 -> MailTone.URGENT
            negativity >= 3 -> MailTone.NEGATIVE
            notificationHits >= 2 && positiveHits == 0 && negativeHits == 0 -> MailTone.NOTIFICATION
            positiveHits > negativeHits && positiveHits >= 2 -> MailTone.POSITIVE
            else -> MailTone.NEUTRAL
        }
        val totalHits = urgentHits + negativeHits + notificationHits + positiveHits
        val confidence = when {
            totalHits == 0 -> 0.3
            else -> (0.4 + totalHits * 0.1).coerceAtMost(0.9)
        }
        return ToneResult(tone, urgency, negativity, confidence, matched.distinct())
    }

    private fun countHits(text: String, words: List<String>, matched: MutableList<String>): Int {
        var hits = 0
        for (word in words) {
            if (text.contains(word)) {
                hits++
                matched.add(word)
            }
        }
        return hits
    }

    companion object {
        val DEFAULT_URGENT = listOf(
            "urgent", "immediately", "asap", "action required", "final notice", "deadline", "expires today",
            "紧急", "尽快", "立即", "马上", "最后期限", "今天截止", "重要通知",
        )
        val DEFAULT_NEGATIVE = listOf(
            "failed", "failure", "declined", "rejected", "overdue", "suspended", "warning", "problem",
            "error", "unauthorized", "violation", "delay", "cancelled", "sorry",
            "失败", "拒绝", "逾期", "暂停", "警告", "异常", "错误", "未授权", "取消", "抱歉", "抱歉打扰",
        )
        val DEFAULT_NOTIFICATION = listOf(
            "notification", "reminder", "verification code", "security code", "your order", "has been shipped",
            "statement", "receipt", "confirmation", "notice", "alert",
            "通知", "提醒", "验证码", "订单", "已发货", "账单", "收据", "确认", "公告",
        )
        val DEFAULT_POSITIVE = listOf(
            "thanks", "thank you", "congratulations", "welcome", "great news", "happy", "appreciate",
            "谢谢", "感谢", "恭喜", "欢迎", "好消息", "愉快", "赞赏",
        )
    }
}