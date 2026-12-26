package net.thunderbird.protocols.ews

import org.w3c.dom.Element
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Locale
import java.util.TimeZone

enum class DeleteMode(val value: String) {
    MoveToDeletedItems("MoveToDeletedItems"),
    SoftDelete("SoftDelete"),
    HardDelete("HardDelete"),
}

/**
 * Small, dependency-free Exchange Web Services client (SOAP / Exchange 2007 SP1+).
 * Supports the mail operations Thunderbird for Android needs: folders, synchronization,
 * item fetch (including full MIME), send, move, delete and read-flag updates.
 *
 * Not implemented here: calendar/contacts, impersonation, streaming/pull notifications.
 */
@Suppress("TooManyFunctions")
class EwsClient(
    private val endpoint: EwsEndpoint,
    private val auth: EwsAuth,
    private val transport: EwsHttpTransport = HttpUrlConnectionTransport(),
    private val version: EwsVersion = EwsVersion.Exchange2013_SP1,
    private val userAgent: String = "Thunderbird-Android-EWS/1.0",
) {
    fun getFolder(folderId: String = "inbox"): EwsFolder {
        val body = buildString {
            append("<m:GetFolder>")
            append("<m:FolderShape><t:BaseShape>Default</t:BaseShape>")
            append("<t:AdditionalProperties>")
            append("<t:FieldURI FieldURI=\"folder:DisplayName\"/>")
            append("<t:FieldURI FieldURI=\"folder:TotalCount\"/>")
            append("<t:FieldURI FieldURI=\"folder:UnreadCount\"/>")
            append("</t:AdditionalProperties></m:FolderShape>")
            append("<m:FolderIds>").append(folderIdElement(folderId)).append("</m:FolderIds>")
            append("</m:GetFolder>")
        }
        val response = call(body)
        val folder = response.firstDescendant("Folder") ?: throw EwsException("GetFolder returned no folder")
        return parseFolder(folder)
    }

    fun listChildFolders(parentFolderId: String): List<EwsFolder> {
        val body = buildString {
            append("<m:FindFolder Traversal=\"Shallow\">")
            append("<m:FolderShape><t:BaseShape>Default</t:BaseShape></m:FolderShape>")
            append("<m:ParentFolderIds>").append(folderIdElement(parentFolderId)).append("</m:ParentFolderIds>")
            append("</m:FindFolder>")
        }
        val response = call(body)
        return response.descendants("Folder").map(::parseFolder)
    }

    fun findMessages(folderId: String, maxItems: Int = 50, offset: Int = 0): List<EwsMessageSummary> {
        val body = buildString {
            append("<m:FindItem Traversal=\"Shallow\">")
            append(messageShape())
            append("<m:IndexedPageItemView MaxEntriesReturned=\"").append(maxItems.coerceIn(1, 1000))
            append("\" Offset=\"").append(offset.coerceAtLeast(0)).append("\" BasePoint=\"Beginning\"/>")
            append("<m:ParentFolderIds>").append(folderIdElement(folderId)).append("</m:ParentFolderIds>")
            append("</m:FindItem>")
        }
        val response = call(body)
        return response.descendants("Message").mapNotNull(::parseMessage)
    }

    fun getMessageSummaries(itemIds: List<String>): List<EwsMessageSummary> {
        if (itemIds.isEmpty()) return emptyList()
        val body = buildString {
            append("<m:GetItem>")
            append(messageShape())
            append("<m:ItemIds>")
            itemIds.forEach { append("<t:ItemId Id=\"${EwsXml.escape(it)}\"/>") }
            append("</m:ItemIds>")
            append("</m:GetItem>")
        }
        val response = call(body)
        return response.descendants("Message").mapNotNull(::parseMessage)
    }

    /** Fetches the complete RFC 5322 message body (MIME) for [itemId]. */
    fun getMime(itemId: String): ByteArray {
        val body = buildString {
            append("<m:GetItem>")
            append("<m:ItemShape><t:BaseShape>IdOnly</t:BaseShape><t:IncludeMimeContent>true</t:IncludeMimeContent></m:ItemShape>")
            append("<m:ItemIds><t:ItemId Id=\"${EwsXml.escape(itemId)}\"/></m:ItemIds>")
            append("</m:GetItem>")
        }
        val response = call(body)
        val mimeElement = response.firstDescendant("MimeContent")
            ?: throw EwsException("GetItem returned no MimeContent for $itemId")
        return decodeBase64(mimeElement.textContent)
    }

    /** Fetches the plain-text body of a message item (used for on-device translation). */
    fun getTextBody(itemId: String): String? {
        val body = buildString {
            append("<m:GetItem>")
            append("<m:ItemShape><t:BaseShape>IdOnly</t:BaseShape><t:BodyTypes>Text</t:BodyTypes></m:ItemShape>")
            append("<m:ItemIds><t:ItemId Id=\"${EwsXml.escape(itemId)}\"/></m:ItemIds>")
            append("</m:GetItem>")
        }
        val response = call(body)
        return response.firstDescendant("Body")?.textContent?.takeIf { it.isNotBlank() }
    }

    /**
     * Sends a complete MIME message. Exchange accepts the raw message via CreateItem/Message/MimeContent,
     * so features like inline attachments and custom headers are preserved exactly as composed.
     */
    fun sendMime(mime: ByteArray, saveToSentItems: Boolean = true): String? {
        val disposition = if (saveToSentItems) "SendAndSaveCopy" else "SendOnly"
        val body = buildString {
            append("<m:CreateItem MessageDisposition=\"$disposition\">")
            if (saveToSentItems) {
                append("<m:SavedItemFolderId><t:DistinguishedFolderId Id=\"sentitems\"/></m:SavedItemFolderId>")
            }
            append("<m:Items><t:Message>")
            append("<t:MimeContent CharacterSet=\"UTF-8\">").append(encodeBase64(mime)).append("</t:MimeContent>")
            append("</t:Message></m:Items>")
            append("</m:CreateItem>")
        }
        val response = call(body)
        return response.firstDescendant("ItemId")?.attrOrNull("Id")
    }

    fun moveItems(itemIds: List<String>, destinationFolderId: String): List<ItemId> {
        if (itemIds.isEmpty()) return emptyList()
        val body = buildString {
            append("<m:MoveItem>")
            append("<m:ToFolderId>").append(folderIdElement(destinationFolderId)).append("</m:ToFolderId>")
            append("<m:ItemIds>")
            itemIds.forEach { append("<t:ItemId Id=\"${EwsXml.escape(it)}\"/>") }
            append("</m:ItemIds>")
            append("</m:MoveItem>")
        }
        val response = call(body)
        return response.descendants("ItemId").mapNotNull { id ->
            id.attrOrNull("Id")?.let { ItemId(it, id.attrOrNull("ChangeKey")) }
        }
    }

    fun deleteItems(itemIds: List<String>, mode: DeleteMode = DeleteMode.MoveToDeletedItems) {
        if (itemIds.isEmpty()) return
        val body = buildString {
            append("<m:DeleteItem DeleteType=\"${mode.value}\" SendMeetingCancellations=\"SendToNone\">")
            append("<m:ItemIds>")
            itemIds.forEach { append("<t:ItemId Id=\"${EwsXml.escape(it)}\"/>") }
            append("</m:ItemIds>")
            append("</m:DeleteItem>")
        }
        call(body)
    }

    fun markRead(itemIds: List<String>, read: Boolean = true) {
        if (itemIds.isEmpty()) return
        val body = buildString {
            append("<m:UpdateItem ConflictResolution=\"AlwaysOverwrite\" MessageDisposition=\"SaveOnly\">")
            append("<m:ItemChanges>")
            itemIds.forEach { id ->
                append("<t:ItemChange><t:ItemId Id=\"${EwsXml.escape(id)}\"/>")
                append("<t:Updates><t:SetItemField><t:FieldURI FieldURI=\"message:IsRead\"/>")
                append("<t:Message><t:IsRead>").append(if (read) "true" else "false").append("</t:IsRead></t:Message>")
                append("</t:SetItemField></t:Updates></t:ItemChange>")
            }
            append("</m:ItemChanges>")
            append("</m:UpdateItem>")
        }
        call(body)
    }

    /**
     * Incremental folder sync. Pass the previous [syncState] to get only changes since then;
     * pass `null` for the initial snapshot.
     */
    fun syncFolderItems(folderId: String, syncState: String?, maxChanges: Int = 100): EwsSyncPage {
        val body = buildString {
            append("<m:SyncFolderItems>")
            append("<m:ItemShape><t:BaseShape>IdOnly</t:BaseShape></m:ItemShape>")
            append("<m:SyncFolderId>").append(folderIdElement(folderId)).append("</m:SyncFolderId>")
            if (syncState != null) append("<m:SyncState>").append(EwsXml.escape(syncState)).append("</m:SyncState>")
            append("<m:MaxChangesReturned>").append(maxChanges.coerceIn(1, 512)).append("</m:MaxChangesReturned>")
            append("<m:SyncScope>NormalItems</m:SyncScope>")
            append("</m:SyncFolderItems>")
        }
        val response = call(body)
        val message = response.firstDescendant("SyncFolderItemsResponseMessage")
            ?: throw EwsException("SyncFolderItems returned no response message")
        val created = ArrayList<ItemId>()
        val updated = ArrayList<ItemId>()
        val deleted = ArrayList<String>()
        EwsXml.child(message, "Changes")?.let { changes ->
            for (change in EwsXml.children(changes)) {
                val ids = EwsXml.descendants(change, "ItemId").mapNotNull { it.attrOrNull("Id") }
                when (change.localName) {
                    "Create" -> ids.forEach { created.add(ItemId(it)) }
                    "Update" -> ids.forEach { updated.add(ItemId(it)) }
                    "Delete" -> ids.forEach { deleted.add(it) }
                }
            }
        }
        return EwsSyncPage(
            syncState = EwsXml.text(message, "SyncState").orEmpty(),
            includesLastItemInRange = EwsXml.text(message, "IncludesLastItemInRange")?.toBooleanStrictOrNull() ?: true,
            createdIds = created,
            updatedIds = updated,
            deletedIds = deleted,
        )
    }

    private fun call(requestBody: String): Element {
        val payload = EwsXml.envelope(version, requestBody).toByteArray(Charsets.UTF_8)
        val headers = buildMap {
            put("Content-Type", "text/xml; charset=utf-8")
            put("Accept", "text/xml")
            put("User-Agent", userAgent)
            when (auth) {
                is EwsAuth.Basic -> put(
                    "Authorization",
                    "Basic " + encodeBase64("${auth.username}:${auth.password}".toByteArray(Charsets.UTF_8)),
                )
                is EwsAuth.Bearer -> put("Authorization", "Bearer ${auth.accessToken}")
            }
        }
        val response = try {
            transport.execute(endpoint.url, headers, payload)
        } catch (e: Exception) {
            throw EwsTransportException("EWS request to ${endpoint.url} failed", e)
        }
        if (response.statusCode == 401 || response.statusCode == 403) {
            throw EwsAuthException("EWS authentication failed (HTTP ${response.statusCode})")
        }
        if (response.statusCode !in 200..299) {
            val hint = String(response.body, Charsets.UTF_8).take(300)
            throw EwsHttpException(response.statusCode, "EWS request failed with HTTP ${response.statusCode}: $hint")
        }
        val document = try {
            EwsXml.parse(response.body)
        } catch (e: Exception) {
            throw EwsException("EWS returned invalid XML", errorMessageText = e.message)
        }
        val bodyElement = EwsXml.child(document, "Body") ?: throw EwsException("SOAP body missing")
        EwsXml.child(bodyElement, "Fault")?.let { fault ->
            val code = EwsXml.text(fault, "faultcode")
            val message = EwsXml.text(fault, "faultstring") ?: "SOAP fault"
            throw EwsException("EWS SOAP fault: $message", responseCode = code, errorMessageText = message)
        }
        val responseMessages = EwsXml.descendants(bodyElement, "*").filter {
            it.localName.endsWith("ResponseMessage")
        }
        for (message in responseMessages) {
            if (message.attrOrNull("ResponseClass") == "Error") {
                val code = EwsXml.text(message, "ResponseCode")
                val text = EwsXml.text(message, "MessageText")
                if (code == "ErrorInvalidCredentials" || code == "ErrorAccessDenied") {
                    throw EwsAuthException("EWS error $code: ${text ?: ""}")
                }
                throw EwsException("EWS error $code: ${text ?: ""}", responseCode = code, errorMessageText = text)
            }
        }
        return bodyElement
    }

    private fun messageShape(): String = buildString {
        append("<m:ItemShape><t:BaseShape>IdOnly</t:BaseShape><t:AdditionalProperties>")
        append("<t:FieldURI FieldURI=\"item:ItemId\"/>")
        append("<t:FieldURI FieldURI=\"item:Subject\"/>")
        append("<t:FieldURI FieldURI=\"item:DateTimeReceived\"/>")
        append("<t:FieldURI FieldURI=\"message:From\"/>")
        append("<t:FieldURI FieldURI=\"message:ToRecipients\"/>")
        append("<t:FieldURI FieldURI=\"message:IsRead\"/>")
        append("<t:FieldURI FieldURI=\"item:Preview\"/>")
        append("<t:FieldURI FieldURI=\"message:InternetMessageId\"/>")
        append("</t:AdditionalProperties></m:ItemShape>")
    }

    private fun folderIdElement(folderId: String): String = when (folderId) {
        "inbox", "sentitems", "drafts", "deleteditems", "outbox", "archive", "junkemail" ->
            "<t:DistinguishedFolderId Id=\"$folderId\"/>"
        else -> "<t:FolderId Id=\"${EwsXml.escape(folderId)}\"/>"
    }

    private fun parseFolder(element: Element): EwsFolder = EwsFolder(
        id = EwsXml.firstDescendant(element, "FolderId")?.attrOrNull("Id").orEmpty(),
        changeKey = EwsXml.firstDescendant(element, "FolderId")?.attrOrNull("ChangeKey"),
        displayName = EwsXml.text(element, "DisplayName"),
        folderClass = EwsXml.text(element, "FolderClass"),
        totalCount = EwsXml.intText(element, "TotalCount"),
        unreadCount = EwsXml.intText(element, "UnreadCount"),
    )

    private fun parseMessage(element: Element): EwsMessageSummary? {
        val id = EwsXml.firstDescendant(element, "ItemId")?.attrOrNull("Id") ?: return null
        val changeKey = EwsXml.firstDescendant(element, "ItemId")?.attrOrNull("ChangeKey")
        val from = EwsXml.firstDescendant(element, "From")?.let { fromElement ->
            val mailbox = EwsXml.firstDescendant(fromElement, "Mailbox") ?: fromElement
            EwsXml.text(mailbox, "Address") ?: EwsXml.text(mailbox, "EmailAddress") ?: EwsXml.text(mailbox, "Name")
        }
        val to = EwsXml.child(element, "ToRecipients")?.let { recipients ->
            EwsXml.childrenByLocalName(recipients, "Mailbox").mapNotNull { EwsXml.text(it, "EmailAddress") ?: EwsXml.text(it, "Address") }
        }.orEmpty()
        return EwsMessageSummary(
            id = id,
            changeKey = changeKey,
            subject = EwsXml.text(element, "Subject"),
            from = from,
            to = to,
            dateEpochMillis = parseEwsDate(EwsXml.text(element, "DateTimeReceived")),
            isRead = EwsXml.text(element, "IsRead")?.toBooleanStrictOrNull() ?: false,
            preview = EwsXml.text(element, "Preview"),
            internetMessageId = EwsXml.text(element, "InternetMessageId"),
        )
    }

    private fun parseEwsDate(value: String?): Long? {
        if (value == null) return null
        return try {
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            format.parse(value.take(19))?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeBase64(bytes: ByteArray): String = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(bytes)

    private fun decodeBase64(text: String): ByteArray = try {
        Base64.getMimeDecoder().decode(text.trim())
    } catch (e: IllegalArgumentException) {
        throw EwsException("Invalid base64 in EWS MimeContent", errorMessageText = e.message)
    }
}