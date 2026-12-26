package net.thunderbird.mailguard

data class NotificationSettings(
    /** One-key master switch for smart notification noise reduction. */
    val noiseReductionEnabled: Boolean = true,
    val notifyOnMarketing: Boolean = false,
    val notifyOnBills: Boolean = false,
    val notifyOnUnknown: Boolean = false,
    /** Unknown senders above this local reputation score may still notify. */
    val minReputationForUnknown: Int = 55,
)

data class NotificationDecision(val shouldNotify: Boolean, val reason: String)

/**
 * Decides whether a new message should raise a notification.
 * With noise reduction on: ads/marketing and bills are silenced; replies from people and important
 * mail still notify. Turning the master switch off reverts to "notify everything".
 */
class NotificationFilter(settings: NotificationSettings = NotificationSettings()) {
    var settings: NotificationSettings = settings
        private set

    fun setNoiseReduction(enabled: Boolean) {
        settings = settings.copy(noiseReductionEnabled = enabled)
    }

    fun evaluate(
        classification: Classification,
        reputation: ReputationScore,
        tone: ToneResult? = null,
        isStarred: Boolean = false,
        mentionsUser: Boolean = false,
    ): NotificationDecision {
        if (isStarred || mentionsUser) return NotificationDecision(true, "important signal (starred or @mention)")
        if (!settings.noiseReductionEnabled) return NotificationDecision(true, "noise reduction off")
        return when (classification.category) {
            EmailCategory.MARKETING ->
                if (settings.notifyOnMarketing) NotificationDecision(true, "marketing notifications enabled")
                else NotificationDecision(false, "marketing / ads silenced")
            EmailCategory.BILL ->
                if (settings.notifyOnBills) NotificationDecision(true, "bill notifications enabled")
                else NotificationDecision(false, "bills silenced by preference")
            EmailCategory.PERSONAL -> NotificationDecision(true, "personal mail")
            EmailCategory.NOTIFICATION -> {
                if (tone?.tone == MailTone.URGENT) NotificationDecision(true, "urgent notification")
                else if (reputation.score >= 35 || reputation.tier == ReputationTier.TRUSTED) {
                    NotificationDecision(true, "service notification from known sender")
                } else {
                    NotificationDecision(false, "low-reputation automated notification")
                }
            }
            EmailCategory.NEWSLETTER -> NotificationDecision(false, "newsletter")
            EmailCategory.UNKNOWN -> when {
                reputation.score >= settings.minReputationForUnknown -> NotificationDecision(true, "unknown sender but trusted history (${reputation.score})")
                settings.notifyOnUnknown -> NotificationDecision(true, "unknown senders enabled")
                tone?.tone == MailTone.URGENT -> NotificationDecision(true, "urgent tone from unknown sender")
                else -> NotificationDecision(false, "unknown sender, low reputation")
            }
        }
    }
}