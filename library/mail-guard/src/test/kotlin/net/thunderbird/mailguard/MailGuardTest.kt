package net.thunderbird.mailguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class HtmlSanitizerTest {
    private val sanitizer = HtmlSanitizer()

    @Test
    fun blocksScriptsEventsAndJavascriptUrls() {
        val html = """
            <p onclick="steal()">Hello</p>
            <script>alert(1)</script>
            <a href="javascript:alert(2)">click</a>
            <a href="https://example.com/page">ok</a>
        """.trimIndent()
        val result = sanitizer.sanitize(html)
        assertFalse(result.html.contains("<script"))
        assertFalse(result.html.contains("alert(1)"))
        assertFalse(result.html.contains("onclick"))
        assertFalse(result.html.contains("javascript:"))
        assertTrue(result.html.contains("href=\"https://example.com/page\""))
        assertTrue(result.neutralizedActiveContent.isNotEmpty())
        assertEquals("Hello\nclick\nok", result.plainText.replace(Regex("\n+"), "\n").trim())
    }

    @Test
    fun trackingPixelIsBlockedAndReplacedWithPlaceholder() {
        val html = """<img src="https://track.example.com/open.gif?id=1" width="1" height="1">"""
        val result = sanitizer.sanitize(html)
        assertEquals(1, result.trackingPixels.size)
        assertEquals(ResourceKind.TRACKING_PIXEL, result.trackingPixels[0].kind)
        assertTrue(result.html.contains(HtmlSanitizer.PLACEHOLDER_IMAGE))
        assertTrue(result.html.contains("data-original-src=\"https://track.example.com/open.gif?id=1\""))
        assertTrue(result.html.contains("data-tracking-pixel=\"true\""))
        assertFalse(result.html.contains(" src=\"https://track.example.com"))
        assertTrue(result.hasRemoteContent)
    }

    @Test
    fun knownTrackerUrlIsBlockedEvenWhenRemoteImagesAllowed() {
        val html = """<img src="https://facebook.com/tr?id=123" width="200" height="200">""" +
            """<img src="https://cdn.example.com/photo.jpg" width="600" height="400">"""
        val result = sanitizer.sanitize(html, SanitizeOptions(allowRemoteImages = true))
        assertTrue(result.html.contains("data-original-src=\"https://facebook.com/tr?id=123\""))
        assertTrue(result.html.contains("data-tracking-pixel=\"true\""))
        assertTrue(result.html.contains("src=\"https://cdn.example.com/photo.jpg\""))
        assertTrue(result.html.contains("referrerpolicy=\"no-referrer\""))
        assertEquals(1, result.trackingPixels.size)
        assertEquals(1, result.blockedResources.size)
    }

    @Test
    fun remoteImageBlockedByDefault() {
        val result = sanitizer.sanitize("""<img src="https://cdn.example.com/photo.jpg" alt="x">""")
        assertEquals(1, result.blockedResources.size)
        assertEquals(ResourceKind.IMAGE, result.blockedResources[0].kind)
        assertTrue(result.html.contains(HtmlSanitizer.PLACEHOLDER_IMAGE))
        assertTrue(result.html.contains("alt=\"x\""))
    }

    @Test
    fun cssSandboxInStyleBlock() {
        val html = """
            <style>
              @import url("https://evil.example/x.css");
              .a { position: fixed; top: 0; left: 0; z-index: 99999; color: red; }
              .b { background-image: url(https://t.example/bg.png); font-weight: bold; }
              .c { width: expression(alert(1)); color: blue; }
            </style>
            <p class="a">text</p>
        """.trimIndent()
        val result = sanitizer.sanitize(html)
        assertFalse(result.html.contains("@import"))
        assertFalse(result.html.contains("position:fixed"))
        assertFalse(result.html.contains("position:fixed") || result.html.contains("position: fixed"))
        assertFalse(result.html.contains("expression("))
        assertFalse(result.html.contains("t.example/bg.png"))
        assertTrue(result.html.contains("color:red"))
        assertTrue(result.html.contains("font-weight:bold"))
        assertTrue(result.html.contains("color:blue"))
        assertTrue(result.html.contains("z-index:10"))
        assertTrue(result.cssResult.removedRules.any { it.contains("@import") })
        assertTrue(result.blockedResources.any { it.kind == ResourceKind.STYLESHEET })
    }

    @Test
    fun inlineStyleSanitized() {
        val html = """<div style="position: fixed; background-image: url(https://t.example/x.png); z-index: 500; color: green; width: expression(1)">x</div>"""
        val result = sanitizer.sanitize(html)
        assertFalse(result.html.contains("position: fixed"))
        assertFalse(result.html.contains("t.example/x.png"))
        assertFalse(result.html.contains("expression"))
        assertTrue(result.html.contains("color:green"))
        assertTrue(result.html.contains("z-index:10"))
    }

    @Test
    fun dangerousElementsRemoved() {
        val html = """
            <iframe src="https://evil.example"></iframe>
            <svg onload="alert(1)"><script>alert(2)</script></svg>
            <form action="https://evil.example"><input name="p"></form>
            <object data="x"></object>
            <p>safe</p>
        """.trimIndent()
        val result = sanitizer.sanitize(html)
        assertFalse(result.html.contains("<iframe"))
        assertFalse(result.html.contains("<svg"))
        assertFalse(result.html.contains("<form"))
        assertFalse(result.html.contains("<object"))
        assertTrue(result.html.contains("<p>safe</p>"))
        assertTrue(result.removedElements.containsAll(listOf("iframe", "svg", "form", "object")))
    }

    @Test
    fun keepsDataImagesButDropsSvgData() {
        val png = "data:image/png;base64,iVBORw0KGgo="
        val svg = "data:image/svg+xml;base64,PHN2Zz4="
        val result = sanitizer.sanitize("""<img src="$png"><img src="$svg">""")
        assertTrue(result.html.contains(png))
        assertFalse(result.html.contains("svg+xml"))
    }

    @Test
    fun cssSanitizerHandlesMediaAndKeyframes() {
        val css = """
            @media (max-width: 600px) {
              .x { position: sticky; color: #333; background: url('https://track.example/a.png') }
            }
            @font-face { font-family: evil; src: url(https://evil.example/f.woff); }
            @keyframes spin { from { transform: rotate(0) } to { transform: rotate(360deg) } }
        """.trimIndent()
        val result = CssSanitizer.sanitizeStyleSheet(css)
        assertFalse(result.css.contains("position:sticky"))
        assertFalse(result.css.contains("track.example"))
        assertTrue(result.css.contains("color:#333"))
        assertFalse(result.css.contains("@font-face"))
        assertTrue(result.css.contains("@keyframes spin"))
    }

    @Test
    fun plainTextConversion() {
        val result = sanitizer.sanitize("<html><body><p>Hello &amp; welcome</p><p>Line two</p></body></html>")
        assertTrue(result.plainText.startsWith("Hello & welcome"))
        assertTrue(result.plainText.contains("Line two"))
    }
}

class PrivacyAndIntelligenceTest {
    @Test
    fun remoteContentPolicyTrustAndOnceToken() {
        var now = 1_000L
        val policy = RemoteContentPolicy(now = { now }, onceTokenLifetimeMillis = 5_000)
        assertEquals(RemoteContentPolicy.Decision.BLOCK, policy.decide("a@example.com"))
        policy.trustSender("A@example.com")
        assertEquals(RemoteContentPolicy.Decision.LOAD, policy.decide("a@example.com"))
        policy.revokeSender("a@example.com")
        val token = policy.issueOnceToken("a@example.com")
        assertEquals(RemoteContentPolicy.Decision.LOAD_ONCE, policy.decide("a@example.com", token))
        assertEquals(RemoteContentPolicy.Decision.BLOCK, policy.decide("a@example.com", token))
        val token2 = policy.issueOnceToken("a@example.com")
        now += 6_000
        assertEquals(RemoteContentPolicy.Decision.BLOCK, policy.decide("a@example.com", token2))
    }

    @Test
    fun reputationScoreRisesWithHistoryAndFallsWithSpamAndDkimFailures() {
        val store = ReputationStore()
        assertEquals(ReputationTier.UNKNOWN, store.score("new@example.com").tier)
        assertTrue(store.score("new@example.com").score == 40)

        repeat(5) {
            store.recordReceived("friend@example.com", dkimPassed = true)
            store.recordReplied("friend@example.com")
        }
        store.markContact("friend@example.com")
        val trusted = store.score("friend@example.com")
        assertTrue(trusted.score >= 75)
        assertEquals(ReputationTier.TRUSTED, trusted.tier)

        repeat(3) { store.recordReceived("bad@example.com", dkimPassed = false); store.recordSpam("bad@example.com") }
        val bad = store.score("bad@example.com")
        assertEquals(ReputationTier.SUSPICIOUS, bad.tier)
        assertTrue(bad.score < 35)
    }

    @Test
    fun reputationPersistsToFile() {
        val file = File.createTempFile("reputation", ".tsv")
        file.delete()
        val store = ReputationStore(file)
        store.recordReceived("Friend@Example.com", dkimPassed = true)
        store.markContact("friend@example.com")
        val reloaded = ReputationStore(file)
        assertNotNull(reloaded.get("friend@example.com"))
        assertEquals(1, reloaded.get("friend@example.com")!!.received)
        assertTrue(reloaded.get("friend@example.com")!!.isContact)
        file.delete()
    }

    @Test
    fun relationshipGraphBuildsUndirectedWeightedEdges() {
        val graph = RelationshipGraph()
        graph.addMessage("Alice <alice@example.com>", listOf("bob@example.com"), cc = listOf("carol@example.com"))
        graph.addMessage("alice@example.com", listOf("bob@example.com"))
        assertEquals(2, graph.neighbors("alice@example.com")["bob@example.com"])
        assertEquals(1, graph.neighbors("carol@example.com")["alice@example.com"])
        val topEdge = graph.edges().first()
        assertEquals("alice@example.com", topEdge.a)
        assertEquals("bob@example.com", topEdge.b)
        assertEquals(2, topEdge.weight)
        assertEquals(3, graph.nodes().size)
        assertTrue(graph.toDot().contains("--"))
    }

    @Test
    fun sentimentAnalyzerFlagsUrgentAndNegative() {
        val analyzer = SentimentAnalyzer()
        val urgent = analyzer.analyze("URGENT: action required", "Please reply immediately, the deadline is today.")
        assertEquals(MailTone.URGENT, urgent.tone)
        assertTrue(urgent.urgency >= 4)

        val negative = analyzer.analyze("Payment failed", "Your payment was declined and the account is suspended due to an error.")
        assertEquals(MailTone.NEGATIVE, negative.tone)
        assertTrue(negative.negativity >= 3)

        val notification = analyzer.analyze("Your verification code", "Here is the security code to confirm your login. This is a notification.")
        assertEquals(MailTone.NOTIFICATION, notification.tone)

        val neutral = analyzer.analyze("Lunch", "See you at noon.")
        assertEquals(MailTone.NEUTRAL, neutral.tone)
    }

    @Test
    fun classifierDetectsMarketingAndBills() {
        val classifier = EmailClassifier()
        val marketing = classifier.classify(
            MailFeatures(
                fromAddress = "promo@shop.example",
                subject = "限时特惠 50% off",
                bodyText = "点击购买，退订请回复",
                headers = mapOf("List-Unsubscribe" to "<mailto:unsub@shop.example>"),
                trackingPixelCount = 2,
            ),
        )
        assertEquals(EmailCategory.MARKETING, marketing.category)
        assertTrue(marketing.confidence >= 0.5)

        val bill = classifier.classify(
            MailFeatures(
                fromAddress = "billing@service.example",
                subject = "Your invoice for December",
                bodyText = "Amount due: ¥30, payment received",
                attachmentNames = listOf("invoice-2026-12.pdf"),
            ),
        )
        assertEquals(EmailCategory.BILL, bill.category)

        val personal = classifier.classify(
            MailFeatures(
                fromAddress = "friend@example.com",
                subject = "Dinner tomorrow?",
                bodyText = "Are you free?",
                senderIsContact = true,
                senderRepliedBefore = true,
                dkimPassed = true,
            ),
        )
        assertEquals(EmailCategory.PERSONAL, personal.category)
    }

    @Test
    fun notificationFilterSilencesAdsAndBillsButNotFriends() {
        val filter = NotificationFilter()
        val classifier = EmailClassifier()
        val store = ReputationStore()
        store.markContact("friend@example.com")
        classifyAndAssert(filter, classifier, EmailCategory.MARKETING, store, "promo@shop.example", "50% off 优惠券 退订", false)
        classifyAndAssert(filter, classifier, EmailCategory.BILL, store, "billing@service.example", "Your invoice 账单", false)
        val personal = classifier.classify(
            MailFeatures("friend@example.com", "Hi", "Lunch?", senderIsContact = true, senderRepliedBefore = true, dkimPassed = true),
        )
        assertTrue(filter.evaluate(personal, store.score("friend@example.com")).shouldNotify)

        // Starred/mention overrides even marketing mute.
        val marketing = classifier.classify(
            MailFeatures("promo@shop.example", "优惠", "促销 退订", headers = mapOf("List-Unsubscribe" to "<x>")),
        )
        assertTrue(filter.evaluate(marketing, store.score("promo@shop.example"), isStarred = true).shouldNotify)

        // One-key switch turns noise reduction off.
        filter.setNoiseReduction(false)
        assertTrue(filter.evaluate(marketing, store.score("promo@shop.example")).shouldNotify)
    }

    private fun classifyAndAssert(
        filter: NotificationFilter,
        classifier: EmailClassifier,
        expected: EmailCategory,
        store: ReputationStore,
        from: String,
        text: String,
        expectedNotify: Boolean,
    ) {
        val classification = classifier.classify(MailFeatures(from, text, text))
        assertEquals(expected, classification.category)
        assertEquals(expectedNotify, filter.evaluate(classification, store.score(from)).shouldNotify)
    }

    @Test
    fun signatureManagerKeepsSignaturesPerAccount() {
        val manager = SignatureManager()
        manager.add(Signature("s1", "acc1", "Work", "Alice\nEngineer", isDefault = true))
        manager.add(Signature("s2", "acc2", "Personal", "Alice"))
        assertEquals("-- \nAlice\nEngineer", manager.render("acc1"))
        assertEquals("-- \nAlice", manager.render("acc2"))
        assertEquals("<div class=\"tfa-signature\">-- <br>Alice</div>", manager.render("acc2", asHtml = true))
        assertNull(manager.render("acc3"))
        manager.add(Signature("s3", "acc1", "Formal", "Best regards, Alice", isDefault = true))
        assertTrue(manager.get("s1")!!.isDefault.not())
        assertFalse(manager.get("s3")!!.isDefault.not())
        assertEquals("-- \nBest regards, Alice", manager.render("acc1"))
        assertEquals(2, manager.forAccount("acc1").size)
    }

    @Test
    fun undoManagerRestoresWithinTtl() {
        var now = 0L
        val undo = UndoManager(now = { now }, ttlMillis = 1_000)
        var restored = false
        val entry = undo.record("Moved 1 message to Archive") { restored = true }
        assertEquals(1_000, entry.expiresAtMillis)
        assertTrue(undo.canUndo())
        now = 500
        assertEquals(entry, undo.undoLast())
        assertTrue(restored)
        assertFalse(undo.canUndo())

        undo.record("Deleted") { restored = false }
        now = 2_000
        assertNull(undo.undoLast())
    }

    @Test
    fun accountHealthMonitorReportsStatesAndQuota() {
        val monitor = AccountHealthMonitor()
        monitor.recordSyncSuccess("a", atMillis = 10)
        assertEquals(HealthState.ONLINE, monitor.status("a").state)

        monitor.updateQuota("a", 850.0, 1000.0)
        assertEquals(HealthState.QUOTA_WARNING, monitor.status("a").state)
        assertEquals(85, monitor.status("a").quotaPercent)
        monitor.updateQuota("a", 980.0, 1000.0)
        assertEquals(HealthState.QUOTA_FULL, monitor.status("a").state)

        monitor.updateQuota("a", 100.0, 1000.0)
        monitor.recordFailure("a", FailureKind.AUTH, "Invalid credentials", atMillis = 20)
        assertEquals(HealthState.AUTH_REQUIRED, monitor.status("a").state)
        assertTrue(monitor.isAuthenticatedFailure("a"))

        monitor.recordFailure("b", FailureKind.NETWORK, "No route to host", atMillis = 21)
        assertEquals(HealthState.OFFLINE, monitor.status("b").state)
        monitor.recordFailure("c", FailureKind.PROTOCOL, "SOAP fault", atMillis = 22)
        assertEquals(HealthState.SYNC_FAILED, monitor.status("c").state)
        assertEquals(HealthState.NEVER_SYNCED, monitor.status("d").state)

        // Auth failures sort first in the panel.
        assertEquals("a", monitor.snapshot().first().accountId)
    }

    @Test
    fun unifiedInboxMergesAndFiltersByAccount() {
        val inbox = UnifiedInbox()
        val a1 = InboxMessage("a", "m1", "inbox", "x@example.com", subject = "a1", timestampMillis = 100)
        val a2 = InboxMessage("a", "m2", "inbox", "y@example.com", subject = "a2", timestampMillis = 300, isRead = true)
        val b1 = InboxMessage("b", "m1", "inbox", "z@example.com", subject = "b1", timestampMillis = 200)
        val view = inbox.build(mapOf("a" to listOf(a1, a2), "b" to listOf(b1)))
        assertEquals(listOf("a2", "b1", "a1"), view.messages.map { it.subject })
        assertEquals(2, view.totalUnread)
        assertEquals(mapOf("a" to 1, "b" to 1), view.unreadByAccount)

        val onlyB = inbox.build(mapOf("a" to listOf(a1, a2), "b" to listOf(b1)), selectedAccountId = "b")
        assertEquals(listOf("b1"), onlyB.messages.map { it.subject })

        val unread = inbox.build(mapOf("a" to listOf(a1, a2), "b" to listOf(b1)), onlyUnread = true)
        assertEquals(listOf("b1", "a1"), unread.messages.map { it.subject })
    }

    @Test
    fun composerSendsMimeAndCanPreserveActiveContent() {
        val composer = HtmlEmailComposer()
        val draft = EmailDraft(
            from = "alice@example.com",
            to = listOf("bob@example.com"),
            cc = listOf("carol@example.com"),
            subject = "测试邮件",
            plainText = "Hello plain",
            htmlBody = "<p>Hello</p><script>document.write('js in mail')</script>",
            allowActiveContent = true,
            dateMillis = 1_797_760_800_000L,
        )
        val raw = String(composer.compose(draft), Charsets.UTF_8)
        assertTrue(raw.contains("Subject: =?UTF-8?B?"))
        assertTrue(raw.contains("Content-Type: multipart/alternative; boundary="))
        assertTrue(raw.contains("From: alice@example.com"))
        val htmlPart = extractHtmlBody(raw)
        assertTrue(htmlPart.contains("<script>document.write('js in mail')</script>"))

        val strippedRaw = String(composer.compose(draft.copy(allowActiveContent = false)), Charsets.UTF_8)
        assertFalse(extractHtmlBody(strippedRaw).contains("<script"))
    }

    @Test
    fun translationRunsOfflineAndDetectsLanguage() {
        assertEquals("zh", OfflinePhraseTranslator.detectLanguage("你好，这是一封邮件"))
        assertEquals("en", OfflinePhraseTranslator.detectLanguage("Hello, this is an email"))
        val translator = CachingTranslator(OfflinePhraseTranslator())
        assertEquals("Hello 世界", translator.translate("你好 世界", "zh", "en"))
        assertEquals("请 查看 附件", translator.translate("Please check attachment", "en", "zh"))
        assertEquals("unchanged", translator.translate("unchanged", "en", "en"))
    }

    private fun extractHtmlBody(raw: String): String {
        val boundary = Regex("boundary=\"([^\"]+)\"").find(raw)!!.groupValues[1]
        val parts = raw.split("--$boundary")
        val htmlPartHeaders = parts.first { it.contains("Content-Type: text/html") }
        val encoded = htmlPartHeaders.substringAfter("\r\n\r\n").substringBefore("\r\n--").replace("\r\n", "")
        return String(Base64.getMimeDecoder().decode(encoded.trim()), Charsets.UTF_8)
    }
}