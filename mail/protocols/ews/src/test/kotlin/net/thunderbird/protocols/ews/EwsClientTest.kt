package net.thunderbird.protocols.ews

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

class EwsClientTest {
    private val ts = "http://schemas.microsoft.com/exchange/services/2006/types"
    private val ms = "http://schemas.microsoft.com/exchange/services/2006/messages"

    private class FakeTransport(private val respond: (String, Map<String, String>, ByteArray) -> EwsHttpResponse) : EwsHttpTransport {
        val requests = ArrayList<Triple<String, Map<String, String>, String>>()
        override fun execute(url: String, headers: Map<String, String>, body: ByteArray): EwsHttpResponse {
            requests.add(Triple(url, headers, String(body, Charsets.UTF_8)))
            return respond(url, headers, body)
        }
    }

    private fun envelope(body: String) = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
          <s:Body>$body</s:Body>
        </s:Envelope>
    """.trimIndent().toByteArray()

    private fun client(transport: EwsHttpTransport) = EwsClient(
        endpoint = EwsEndpoint("https://mail.example.com/EWS/Exchange.asmx"),
        auth = EwsAuth.Basic("alice@example.com", "secret"),
        transport = transport,
    )

    @Test
    fun getFolder_sendsWellKnownFolderAndParsesResult() {
        val transport = FakeTransport { _, _, _ ->
            EwsHttpResponse(
                200,
                envelope(
                    "<m:GetFolderResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:GetFolderResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "<m:Folders><t:Folder><t:FolderId Id=\"AAA-Inbox\" ChangeKey=\"ck1\"/>" +
                        "<t:DisplayName>Inbox</t:DisplayName><t:TotalCount>12</t:TotalCount>" +
                        "<t:UnreadCount>3</t:UnreadCount></t:Folder></m:Folders>" +
                        "</m:GetFolderResponseMessage></m:ResponseMessages></m:GetFolderResponse>",
                ),
            )
        }
        val folder = client(transport).getFolder("inbox")
        assertEquals("AAA-Inbox", folder.id)
        assertEquals("Inbox", folder.displayName)
        assertEquals(12, folder.totalCount)
        assertEquals(3, folder.unreadCount)

        val request = transport.requests.single()
        assertEquals("https://mail.example.com/EWS/Exchange.asmx", request.first)
        assertTrue(request.third.contains("<m:GetFolder>"))
        assertTrue(request.third.contains("<t:DistinguishedFolderId Id=\"inbox\"/>"))
        assertTrue(request.third.contains("RequestServerVersion Version=\"Exchange2013_SP1\""))
        val expectedAuth = "Basic " + Base64.getEncoder().encodeToString("alice@example.com:secret".toByteArray())
        assertEquals(expectedAuth, request.second["Authorization"])
    }

    @Test
    fun findMessages_parsesSummaryFields() {
        val transport = FakeTransport { _, _, _ ->
            EwsHttpResponse(
                200,
                envelope(
                    "<m:FindItemResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:FindItemResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "<m:RootFolder><t:Items>" +
                        "<t:Message><t:ItemId Id=\"m1\" ChangeKey=\"c1\"/><t:Subject>Hello</t:Subject>" +
                        "<t:DateTimeReceived>2026-12-20T10:00:00Z</t:DateTimeReceived>" +
                        "<t:From><t:Mailbox><t:Name>Alice</t:Name><t:Address>alice@example.org</t:Address></t:Mailbox></t:From>" +
                        "<t:ToRecipients><t:Mailbox><t:EmailAddress>me@example.org</t:EmailAddress></t:Mailbox></t:ToRecipients>" +
                        "<t:IsRead>true</t:IsRead><t:Preview>Preview text</t:Preview>" +
                        "<t:InternetMessageId>&lt;abc@example.org&gt;</t:InternetMessageId></t:Message>" +
                        "<t:Message><t:ItemId Id=\"m2\"/><t:Subject>Second</t:Subject><t:IsRead>false</t:IsRead></t:Message>" +
                        "</t:Items></m:RootFolder></m:FindItemResponseMessage></m:ResponseMessages></m:FindItemResponse>",
                ),
            )
        }
        val messages = client(transport).findMessages("AAA-Inbox", maxItems = 25, offset = 5)
        assertEquals(2, messages.size)
        val first = messages[0]
        assertEquals("m1", first.id)
        assertEquals("Hello", first.subject)
        assertEquals("alice@example.org", first.from)
        assertEquals(listOf("me@example.org"), first.to)
        assertTrue(first.isRead)
        assertEquals("Preview text", first.preview)
        assertEquals("<abc@example.org>", first.internetMessageId)
        assertEquals(1_797_760_800_000L, first.dateEpochMillis) // 2026-12-20T10:00:00Z
        assertFalse(messages[1].isRead)

        val request = transport.requests.single().third
        assertTrue(request.contains("MaxEntriesReturned=\"25\""))
        assertTrue(request.contains("Offset=\"5\""))
        assertTrue(request.contains("<t:FieldURI FieldURI=\"item:Subject\"/>"))
    }

    @Test
    fun getMime_decodesMimeContent() {
        val mime = "From: a@b.c\r\nSubject: hi\r\n\r\nbody".toByteArray()
        val encoded = Base64.getEncoder().encodeToString(mime)
        val transport = FakeTransport { _, _, _ ->
            EwsHttpResponse(
                200,
                envelope(
                    "<m:GetItemResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:GetItemResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "<m:Items><t:Message><t:MimeContent CharacterSet=\"UTF-8\">$encoded</t:MimeContent>" +
                        "</t:Message></m:Items></m:GetItemResponseMessage></m:ResponseMessages></m:GetItemResponse>",
                ),
            )
        }
        val result = client(transport).getMime("m1")
        assertArrayEquals(mime, result)
        assertTrue(transport.requests.single().third.contains("<t:IncludeMimeContent>true</t:IncludeMimeContent>"))
    }

    @Test
    fun sendMime_postsCreateItemWithMimeContentAndReturnsItemId() {
        val mime = "From: me@example.org\r\nTo: you@example.org\r\n\r\nHello".toByteArray()
        val transport = FakeTransport { _, _, _ ->
            EwsHttpResponse(
                200,
                envelope(
                    "<m:CreateItemResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:CreateItemResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "<m:Items><t:Message><t:ItemId Id=\"sent-1\"/></t:Message></m:Items>" +
                        "</m:CreateItemResponseMessage></m:ResponseMessages></m:CreateItemResponse>",
                ),
            )
        }
        val itemId = client(transport).sendMime(mime, saveToSentItems = true)
        assertEquals("sent-1", itemId)
        val request = transport.requests.single().third
        assertTrue(request.contains("<m:CreateItem MessageDisposition=\"SendAndSaveCopy\">"))
        assertTrue(request.contains("<t:DistinguishedFolderId Id=\"sentitems\"/>"))
        assertTrue(request.contains("<t:MimeContent CharacterSet=\"UTF-8\">"))
    }

    @Test
    fun moveDeleteAndMarkRead_buildExpectedRequests() {
        var lastRequest = ""
        val transport = FakeTransport { _, _, body ->
            lastRequest = String(body)
            val responseBody = when {
                lastRequest.contains("<m:MoveItem>") ->
                    "<m:MoveItemResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:MoveItemResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "<m:Items><t:Message><t:ItemId Id=\"moved-1\" ChangeKey=\"ck9\"/></t:Message></m:Items>" +
                        "</m:MoveItemResponseMessage></m:ResponseMessages></m:MoveItemResponse>"
                lastRequest.contains("<m:DeleteItem") ->
                    "<m:DeleteItemResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:DeleteItemResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "</m:DeleteItemResponseMessage></m:ResponseMessages></m:DeleteItemResponse>"
                else ->
                    "<m:UpdateItemResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:UpdateItemResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "</m:UpdateItemResponseMessage></m:ResponseMessages></m:UpdateItemResponse>"
            }
            EwsHttpResponse(200, envelope(responseBody))
        }
        val ews = client(transport)

        val moved = ews.moveItems(listOf("m1"), "folder-archive")
        assertEquals("moved-1", moved.single().id)
        assertTrue(lastRequest.contains("<t:FolderId Id=\"folder-archive\"/>"))
        assertTrue(lastRequest.contains("<t:ItemId Id=\"m1\"/>"))

        ews.deleteItems(listOf("m1", "m2"), DeleteMode.SoftDelete)
        assertTrue(lastRequest.contains("DeleteType=\"SoftDelete\""))

        ews.markRead(listOf("m1"), read = true)
        assertTrue(lastRequest.contains("<t:FieldURI FieldURI=\"message:IsRead\"/>"))
        assertTrue(lastRequest.contains("<t:IsRead>true</t:IsRead>"))
    }

    @Test
    fun syncFolderItems_parsesChangesAndReturnsSyncState() {
        val transport = FakeTransport { _, _, _ ->
            EwsHttpResponse(
                200,
                envelope(
                    "<m:SyncFolderItemsResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:SyncFolderItemsResponseMessage ResponseClass=\"Success\"><m:ResponseCode>NoError</m:ResponseCode>" +
                        "<m:SyncState>STATE-1</m:SyncState><m:IncludesLastItemInRange>false</m:IncludesLastItemInRange>" +
                        "<m:Changes>" +
                        "<t:Create><t:Message><t:ItemId Id=\"new-1\"/></t:Message></t:Create>" +
                        "<t:Update><t:Message><t:ItemId Id=\"upd-1\"/></t:Message></t:Update>" +
                        "<t:Delete><t:ItemId Id=\"del-1\"/></t:Delete>" +
                        "</m:Changes></m:SyncFolderItemsResponseMessage></m:ResponseMessages></m:SyncFolderItemsResponse>",
                ),
            )
        }
        val page = client(transport).syncFolderItems("AAA-Inbox", syncState = "STATE-0", maxChanges = 50)
        assertEquals("STATE-1", page.syncState)
        assertFalse(page.includesLastItemInRange)
        assertEquals(listOf("new-1"), page.createdIds.map { it.id })
        assertEquals(listOf("upd-1"), page.updatedIds.map { it.id })
        assertEquals(listOf("del-1"), page.deletedIds)
        assertTrue(transport.requests.single().third.contains("<m:SyncState>STATE-0</m:SyncState>"))
    }

    @Test
    fun responseClassError_throwsWithCode() {
        val transport = FakeTransport { _, _, _ ->
            EwsHttpResponse(
                200,
                envelope(
                    "<m:GetFolderResponse xmlns:m=\"$ms\" xmlns:t=\"$ts\"><m:ResponseMessages>" +
                        "<m:GetFolderResponseMessage ResponseClass=\"Error\"><m:ResponseCode>ErrorAccessDenied</m:ResponseCode>" +
                        "<m:MessageText>Access denied</m:MessageText></m:GetFolderResponseMessage>" +
                        "</m:ResponseMessages></m:GetFolderResponse>",
                ),
            )
        }
        try {
            client(transport).getFolder("inbox")
            fail("expected EwsAuthException")
        } catch (e: EwsAuthException) {
            assertTrue(e.message!!.contains("ErrorAccessDenied"))
        }
    }

    @Test
    fun http401_throwsAuthException() {
        val transport = FakeTransport { _, _, _ -> EwsHttpResponse(401, ByteArray(0)) }
        try {
            client(transport).getFolder("inbox")
            fail("expected EwsAuthException")
        } catch (e: EwsAuthException) {
            assertTrue(e.message!!.contains("401"))
        }
    }

    @Test
    fun bearerAuth_sendsBearerHeader() {
        val transport = FakeTransport { _, _, _ -> EwsHttpResponse(401, ByteArray(0)) }
        val ews = EwsClient(
            endpoint = EwsEndpoint("https://outlook.office365.com/EWS/Exchange.asmx"),
            auth = EwsAuth.Bearer("token-123"),
            transport = transport,
        )
        try {
            ews.getFolder()
        } catch (_: EwsException) {
            // ignored
        }
        assertEquals("Bearer token-123", transport.requests.single().second["Authorization"])
    }

    @Test
    fun autodiscover_followsRedirectAndParsesEwsUrl() {
        val transport = FakeTransport { url, _, _ ->
            if (url.contains("autodiscover.example.com")) {
                EwsHttpResponse(302, ByteArray(0), mapOf("Location" to "https://outlook.office365.com/autodiscover/autodiscover.xml"))
            } else {
                EwsHttpResponse(
                    200,
                    """
                        <?xml version="1.0" encoding="utf-8"?>
                        <Autodiscover xmlns="http://schemas.microsoft.com/exchange/autodiscover/responseschema/2006">
                          <Response xmlns="http://schemas.microsoft.com/exchange/autodiscover/outlook/responseschema/2006a">
                            <User><AutoDiscoverSMTPAddress>alice@example.com</AutoDiscoverSMTPAddress></User>
                            <Account><Protocol>
                              <Type>EXCH</Type>
                              <EwsUrl>https://outlook.office365.com/EWS/Exchange.asmx</EwsUrl>
                              <AsUrl>https://outlook.office365.com/Microsoft-Server-ActiveSync</AsUrl>
                            </Protocol></Account>
                          </Response>
                        </Autodiscover>
                    """.trimIndent().toByteArray(),
                )
            }
        }
        val result = EwsAutodiscover(transport).discover("alice@example.com")
        assertEquals("https://outlook.office365.com/EWS/Exchange.asmx", result.ewsUrl)
        assertEquals("https://outlook.office365.com/Microsoft-Server-ActiveSync", result.asUrl)
        assertEquals("alice@example.com", result.mailboxSmtpAddress)
        assertEquals(2, transport.requests.size)
    }
}