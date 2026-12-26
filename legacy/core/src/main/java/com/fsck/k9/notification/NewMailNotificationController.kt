package com.fsck.k9.notification

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import app.k9mail.legacy.message.controller.MessageReference
import com.fsck.k9.mailstore.LocalMessage
import net.thunderbird.feature.account.AccountId
import net.thunderbird.mailguard.EmailClassifier
import net.thunderbird.mailguard.MailFeatures
import net.thunderbird.mailguard.NotificationFilter
import net.thunderbird.mailguard.NotificationSettings
import net.thunderbird.mailguard.ReputationScore
import net.thunderbird.mailguard.ReputationTier

/**
 * Handle notifications for new messages.
 */
internal class NewMailNotificationController(
    private val notificationManager: NotificationManagerCompat,
    private val newMailNotificationManager: NewMailNotificationManager,
    private val summaryNotificationCreator: SummaryNotificationCreator,
    private val singleMessageNotificationCreator: SingleMessageNotificationCreator,
    private val context: Context,
) {
    private val mailGuardClassifier = EmailClassifier()

    @Synchronized
    fun restoreNewMailNotifications(accounts: List<AccountId>) {
        for (account in accounts) {
            val notificationData = newMailNotificationManager.restoreNewMailNotifications(account)

            if (notificationData != null) {
                processNewMailNotificationData(notificationData)
            }
        }
    }

    @Synchronized
    fun addNewMailNotification(accountId: AccountId, message: LocalMessage, silent: Boolean) {
        if (isSilencedByMailGuard(message)) return
        val notificationData = newMailNotificationManager.addNewMailNotification(accountId, message, silent)

        if (notificationData != null) {
            processNewMailNotificationData(notificationData)
        }
    }

    @Synchronized
    fun removeNewMailNotifications(
        accountId: AccountId,
        clearNewMessageState: Boolean,
        selector: (List<MessageReference>) -> List<MessageReference>,
    ) {
        val notificationData = newMailNotificationManager.removeNewMailNotifications(
            accountId,
            clearNewMessageState,
            selector,
        )

        if (notificationData != null) {
            processNewMailNotificationData(notificationData)
        }
    }

    @Synchronized
    fun clearNewMailNotifications(accountId: AccountId, clearNewMessageState: Boolean) {
        val cancelNotificationIds =
            newMailNotificationManager.clearNewMailNotifications(accountId, clearNewMessageState)

        cancelNotifications(cancelNotificationIds)
    }

    /**
     * Mail Guard notification noise reduction: marketing / bill / newsletter mail stays silent while
     * personal and important mail still notifies. Controlled by the "noise_reduction" preference.
     */
    private fun isSilencedByMailGuard(message: LocalMessage): Boolean {
        val prefs = context.getSharedPreferences(MAIL_GUARD_PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_NOISE_REDUCTION, true)) return false
        return try {
            val from = message.from?.firstOrNull()?.address.orEmpty()
            val classification = mailGuardClassifier.classify(
                MailFeatures(
                    fromAddress = from,
                    subject = message.subject.orEmpty(),
                    bodyText = message.preview.orEmpty(),
                ),
            )
            val reputation = ReputationScore(from, 40, ReputationTier.UNKNOWN, emptyList())
            val decision = NotificationFilter(
                NotificationSettings(
                    noiseReductionEnabled = true,
                    notifyOnMarketing = false,
                    notifyOnBills = false,
                    notifyOnUnknown = false,
                ),
            ).evaluate(classification, reputation)
            !decision.shouldNotify
        } catch (e: RuntimeException) {
            false
        }
    }

    private fun processNewMailNotificationData(notificationData: NewMailNotificationData) {
        cancelNotifications(notificationData.cancelNotificationIds)

        for (singleNotificationData in notificationData.singleNotificationData) {
            createSingleNotification(notificationData.baseNotificationData, singleNotificationData)
        }

        notificationData.summaryNotificationData?.let { summaryNotificationData ->
            createSummaryNotification(notificationData.baseNotificationData, summaryNotificationData)
        }
    }

    private fun cancelNotifications(notificationIds: List<Int>) {
        for (notificationId in notificationIds) {
            notificationManager.cancel(notificationId)
        }
    }

    private fun createSingleNotification(
        baseNotificationData: BaseNotificationData,
        singleNotificationData: SingleNotificationData,
    ) {
        singleMessageNotificationCreator.createSingleNotification(baseNotificationData, singleNotificationData)
    }

    private fun createSummaryNotification(
        baseNotificationData: BaseNotificationData,
        summaryNotificationData: SummaryNotificationData,
    ) {
        summaryNotificationCreator.createSummaryNotification(baseNotificationData, summaryNotificationData)
    }

    companion object {
        private const val MAIL_GUARD_PREFS = "mail_guard_prefs"
        private const val KEY_NOISE_REDUCTION = "noise_reduction"
    }
}
