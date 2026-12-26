package net.thunderbird.mailguard

data class InboxMessage(
    val accountId: String,
    val messageId: String,
    val folderId: String,
    val fromAddress: String,
    val fromName: String? = null,
    val subject: String? = null,
    val preview: String? = null,
    val timestampMillis: Long,
    val isRead: Boolean = false,
    val isStarred: Boolean = false,
    val category: EmailCategory = EmailCategory.UNKNOWN,
)

data class UnifiedInboxView(
    val selectedAccountId: String?,
    val messages: List<InboxMessage>,
    val unreadByAccount: Map<String, Int>,
    val totalUnread: Int,
)

/**
 * Merges all accounts into one time-ordered inbox, or filters down to a single account when
 * [selectedAccountId] is non-null. Pure function on purpose: call it from a ViewModel flow.
 */
class UnifiedInbox {
    fun build(
        messagesByAccount: Map<String, List<InboxMessage>>,
        selectedAccountId: String? = null,
        onlyUnread: Boolean = false,
        limit: Int = 200,
    ): UnifiedInboxView {
        val normalized = messagesByAccount.mapValues { (accountId, messages) ->
            messages.map { if (it.accountId == accountId) it else it.copy(accountId = accountId) }
        }
        val unreadByAccount = normalized.mapValues { (_, list) -> list.count { !it.isRead } }
        val pool = if (selectedAccountId != null) {
            normalized[selectedAccountId] ?: emptyList()
        } else {
            normalized.values.flatten()
        }
        val filtered = if (onlyUnread) pool.filter { !it.isRead } else pool
        val sorted = filtered.sortedWith(
            compareByDescending<InboxMessage> { it.timestampMillis }
                .thenByDescending { it.messageId }
                .thenBy { it.accountId },
        ).take(limit.coerceAtLeast(0))
        return UnifiedInboxView(
            selectedAccountId = selectedAccountId,
            messages = sorted,
            unreadByAccount = unreadByAccount,
            totalUnread = unreadByAccount.values.sum(),
        )
    }
}