package net.thunderbird.mailguard

enum class EmailCategory { PERSONAL, MARKETING, BILL, NOTIFICATION, NEWSLETTER, UNKNOWN }

data class MailFeatures(
    val fromAddress: String,
    val subject: String,
    val bodyText: String = "",
    val headers: Map<String, String> = emptyMap(),
    val trackingPixelCount: Int = 0,
    val hasHtml: Boolean = false,
    val attachmentNames: List<String> = emptyList(),
    val senderIsContact: Boolean = false,
    val senderRepliedBefore: Boolean = false,
    val dkimPassed: Boolean? = null,
)

data class Classification(
    val category: EmailCategory,
    /** 0..1 */
    val confidence: Double,
    val reasons: List<String>,
)

/** Rule-based, fully local classification of marketing mail, bills and personal mail. */
class EmailClassifier {
    fun classify(features: MailFeatures): Classification {
        val reasons = ArrayList<String>()
        var marketing = 0
        var bill = 0
        var personal = 0
        var notification = 0

        val headersLower = features.headers.entries.associate { it.key.lowercase() to it.value.lowercase() }
        if (headersLower.containsKey("list-unsubscribe")) {
            marketing += 3
            reasons.add("List-Unsubscribe header")
        }
        val precedence = headersLower["precedence"]
        if (precedence == "bulk" || precedence == "list") {
            marketing += 2
            reasons.add("Precedence: $precedence")
        }
        if (headersLower["list-id"] != null) {
            marketing += 2
            reasons.add("List-Id header")
        }
        val lowerSubject = features.subject.lowercase()
        val lowerBody = features.bodyText.lowercase()
        val marketingKeywords = listOf(
            "unsubscribe", "退订", "sale", "优惠", "限时", "折扣", "coupon", "优惠券", "newsletter", "订阅",
            "free shipping", "包邮", "促销", "特价", "抢购", "限时特惠", "点击购买", "立即抢购", "% off", "off!",
        )
        val mHits = marketingKeywords.count { lowerSubject.contains(it) || lowerBody.contains(it) }
        if (mHits > 0) {
            marketing += minOf(3, mHits)
            reasons.add("marketing keywords x$mHits")
        }
        if (features.trackingPixelCount > 0) {
            marketing += 1
            reasons.add("tracking pixels x${features.trackingPixelCount}")
        }
        val senderLocal = features.fromAddress.substringBefore('@').lowercase()
        if (senderLocal.contains("noreply") || senderLocal.contains("no-reply") || senderLocal.contains("newsletter") ||
            senderLocal.contains("marketing") || senderLocal.contains("promo")
        ) {
            if (senderLocal.contains("newsletter") || senderLocal.contains("marketing") || senderLocal.contains("promo")) {
                marketing += 2
                reasons.add("marketing sender name")
            } else if (senderLocal.contains("no-reply") || senderLocal.contains("noreply")) {
                notification += 1
                reasons.add("no-reply sender")
            }
        }

        val billKeywords = listOf(
            "invoice", "receipt", "billing statement", "your bill", "amount due", "payment received",
            "order confirmation", "statement", "发票", "账单", "收据", "付款", "已扣款", "订单确认", "充值成功", "支付成功",
        )
        val bHits = billKeywords.count { lowerSubject.contains(it) || lowerBody.contains(it) }
        if (bHits > 0) {
            bill += minOf(4, bHits * 2)
            reasons.add("billing keywords x$bHits")
        }
        if (features.attachmentNames.any { name ->
                val n = name.lowercase()
                n.endsWith(".pdf") || n.contains("invoice") || n.contains("receipt") || n.contains("账单") || n.contains("发票")
            }
        ) {
            bill += 1
            reasons.add("billing attachment")
        }

        if (features.senderIsContact) {
            personal += 3
            reasons.add("sender in contacts")
        }
        if (features.senderRepliedBefore) {
            personal += 2
            reasons.add("replied before")
        }
        if (marketing == 0 && bill == 0 && features.dkimPassed == true) {
            personal += 1
            reasons.add("DKIM passed")
        }
        val notificationKeywords = listOf("verification code", "验证码", "login", "登录", "security alert", "安全警告", "password", "密码", "confirm your", "已发货", "shipped")
        if (notificationKeywords.any { lowerSubject.contains(it) || lowerBody.contains(it) }) {
            notification += 2
            reasons.add("notification keywords")
        }

        val best = listOf(
            EmailCategory.MARKETING to marketing,
            EmailCategory.BILL to bill,
            EmailCategory.PERSONAL to personal,
            EmailCategory.NOTIFICATION to notification,
        ).maxByOrNull { it.second }!!

        if (best.second == 0) {
            return Classification(EmailCategory.UNKNOWN, 0.2, listOf("no strong signals"))
        }
        val total = marketing + bill + personal + notification
        val confidence = (best.second.toDouble() / total).coerceIn(0.3, 0.95)
        return Classification(best.first, confidence, reasons)
    }
}