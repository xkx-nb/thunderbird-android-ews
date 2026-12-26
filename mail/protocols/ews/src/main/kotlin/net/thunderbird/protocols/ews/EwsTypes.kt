package net.thunderbird.protocols.ews

/** Exchange Web Services protocol version sent in `RequestServerVersion`. */
enum class EwsVersion(val headerValue: String) {
    Exchange2007_SP1("Exchange2007_SP1"),
    Exchange2010("Exchange2010"),
    Exchange2010_SP1("Exchange2010_SP1"),
    Exchange2010_SP2("Exchange2010_SP2"),
    Exchange2013("Exchange2013"),
    Exchange2013_SP1("Exchange2013_SP1"),
    Exchange2016("Exchange2016"),
}

/** Authentication for EWS requests. */
sealed interface EwsAuth {
    data class Basic(val username: String, val password: String) : EwsAuth
    data class Bearer(val accessToken: String) : EwsAuth
}

/** EWS endpoint, e.g. https://outlook.office365.com/EWS/Exchange.asmx */
data class EwsEndpoint(val url: String)

/** Base shape requested from Exchange. */
enum class EwsBaseShape { IdOnly, Default, AllProperties }

data class EwsFolder(
    val id: String,
    val changeKey: String?,
    val displayName: String?,
    val folderClass: String?,
    val totalCount: Int?,
    val unreadCount: Int?,
)

data class EwsMessageSummary(
    val id: String,
    val changeKey: String?,
    val subject: String?,
    val from: String?,
    val to: List<String>,
    val dateEpochMillis: Long?,
    val isRead: Boolean,
    val preview: String?,
    val internetMessageId: String?,
)

/** One page of SyncFolderItems changes. */
data class EwsSyncPage(
    val syncState: String,
    val includesLastItemInRange: Boolean,
    val createdIds: List<ItemId>,
    val updatedIds: List<ItemId>,
    val deletedIds: List<String>,
)

data class ItemId(val id: String, val changeKey: String? = null)

open class EwsException(
    message: String,
    val responseCode: String? = null,
    val errorMessageText: String? = null,
) : Exception(message)

class EwsAuthException(message: String) : EwsException(message, responseCode = "ErrorInvalidCredentials")

class EwsHttpException(val statusCode: Int, message: String) : EwsException(message)

class EwsTransportException(message: String, cause: Throwable? = null) : EwsException(message + (cause?.message?.let { ": $it" } ?: ""))