package com.fsck.k9.ui.mailguard

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.thunderbird.mailguard.AccountHealthMonitor
import net.thunderbird.mailguard.EmailCategory
import net.thunderbird.mailguard.EmailClassifier
import net.thunderbird.mailguard.EmailDraft
import net.thunderbird.mailguard.FailureKind
import net.thunderbird.mailguard.HtmlEmailComposer
import net.thunderbird.mailguard.HtmlSanitizer
import net.thunderbird.mailguard.InboxMessage
import net.thunderbird.mailguard.MailFeatures
import net.thunderbird.mailguard.MailTone
import net.thunderbird.mailguard.OfflinePhraseTranslator
import net.thunderbird.mailguard.RelationshipGraph
import net.thunderbird.mailguard.ReputationStore
import net.thunderbird.mailguard.ReputationTier
import net.thunderbird.mailguard.SentimentAnalyzer
import net.thunderbird.mailguard.UndoManager
import net.thunderbird.mailguard.UnifiedInbox
import net.thunderbird.protocols.ews.DeleteMode
import net.thunderbird.protocols.ews.EwsAuth
import net.thunderbird.protocols.ews.EwsAuthException
import net.thunderbird.protocols.ews.EwsAutodiscover
import net.thunderbird.protocols.ews.EwsClient
import net.thunderbird.protocols.ews.EwsEndpoint
import net.thunderbird.protocols.ews.EwsException
import net.thunderbird.protocols.ews.EwsFolder
import net.thunderbird.protocols.ews.EwsHttpException
import net.thunderbird.protocols.ews.EwsMessageSummary
import net.thunderbird.protocols.ews.EwsTransportException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MailRow(
    val id: String,
    val subject: String,
    val from: String,
    val dateMillis: Long?,
    val preview: String,
    val isRead: Boolean,
    val category: EmailCategory,
    val tone: MailTone,
)

data class InboxEntry(
    val accountEmail: String,
    val row: MailRow,
)

data class ContactRow(
    val address: String,
    val degree: Int,
    val score: Int,
    val tier: ReputationTier,
)

data class AccountUi(
    val email: String,
    val endpoint: String,
    val folderCount: Int,
    val totalCount: Int?,
    val unreadCount: Int?,
    val healthLabel: String,
    val healthDetail: String,
    val healthOk: Boolean,
    val lastSyncText: String,
)

data class MailGuardUiState(
    // Add-account form
    val email: String = "",
    val password: String = "",
    val endpoint: String = "",
    val isConnecting: Boolean = false,
    val errorMessage: String? = null,
    // Accounts & unified inbox
    val accounts: List<AccountUi> = emptyList(),
    val selectedAccountId: String? = null,
    val inbox: List<InboxEntry> = emptyList(),
    val totalUnread: Int = 0,
    val contacts: List<ContactRow> = emptyList(),
    val graphNodes: List<Pair<String, Int>> = emptyList(),
    val graphLinks: List<Pair<Int, Int>> = emptyList(),
    // Feedback
    val undoLabel: String? = null,
    val toastMessage: String? = null,
    val translationTitle: String? = null,
    val translationText: String? = null,
    val isTranslating: Boolean = false,
    // Composer (send HTML / script mail through EWS)
    val sendTo: String = "",
    val sendSubject: String = "",
    val sendBody: String = "",
    val allowJs: Boolean = false,
    val isSending: Boolean = false,
    val sendResult: String? = null,
    // Preferences
    val sanitizeReader: Boolean = true,
    val blockTrackers: Boolean = true,
    val cssSandbox: Boolean = true,
    val noiseReduction: Boolean = true,
    val signatureText: String = "",
)

class MailGuardController(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = MailGuardPreferences(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val sanitizer = HtmlSanitizer()
    private val classifier = EmailClassifier()
    private val analyzer = SentimentAnalyzer()
    private val translator = OfflinePhraseTranslator()
    private val composer = HtmlEmailComposer()
    private val reputationStore = ReputationStore(File(appContext.filesDir, "mail_guard_reputation.tsv"))
    private val healthMonitor = AccountHealthMonitor()
    private val undoManager = UndoManager(ttlMillis = 15_000)

    private val sessions = LinkedHashMap<String, EwsSession>()
    private val signatures = LinkedHashMap<String, String>()

    var state by mutableStateOf(
        MailGuardUiState(
            email = prefs.ewsEmail,
            endpoint = prefs.ewsEndpoint,
            sanitizeReader = prefs.sanitizeInReader,
            blockTrackers = prefs.blockTrackingPixels,
            cssSandbox = prefs.cssSandbox,
            noiseReduction = prefs.noiseReduction,
        ),
    )
        private set

    init {
        listOf(prefs.ewsEmail).filter { it.isNotBlank() }.forEach { email ->
            val saved = prefs.signature(email)
            if (saved.isNotEmpty()) signatures[email] = saved
        }
    }

    fun updateEmail(value: String) {
        state = state.copy(email = value)
    }

    fun updatePassword(value: String) {
        state = state.copy(password = value)
    }

    fun updateEndpoint(value: String) {
        state = state.copy(endpoint = value)
    }

    fun updateSendTo(value: String) {
        state = state.copy(sendTo = value)
    }

    fun updateSendSubject(value: String) {
        state = state.copy(sendSubject = value)
    }

    fun updateSendBody(value: String) {
        state = state.copy(sendBody = value)
    }

    fun updateAllowJs(value: Boolean) {
        state = state.copy(allowJs = value)
    }

    fun updateSanitizeReader(value: Boolean) {
        prefs.sanitizeInReader = value
        state = state.copy(sanitizeReader = value)
    }

    fun updateBlockTrackers(value: Boolean) {
        prefs.blockTrackingPixels = value
        state = state.copy(blockTrackers = value)
    }

    fun updateCssSandbox(value: Boolean) {
        prefs.cssSandbox = value
        state = state.copy(cssSandbox = value)
    }

    fun updateNoiseReduction(value: Boolean) {
        prefs.noiseReduction = value
        state = state.copy(noiseReduction = value)
    }

    fun updateSignature(value: String) {
        val owner = signatureOwner()
        if (owner != null) {
            signatures[owner] = value
            prefs.saveSignature(owner, value)
        }
        state = state.copy(signatureText = value)
    }

    fun clearToast() {
        state = state.copy(toastMessage = null)
    }

    fun selectAccount(accountEmail: String?) {
        val owner = accountEmail ?: state.accounts.firstOrNull()?.email
        publish(selectedAccountId = accountEmail)
        state = state.copy(
            signatureText = owner?.let { signatures[it] }.orEmpty(),
            translationTitle = null,
            translationText = null,
        )
    }

    fun connect() {
        val email = state.email.trim()
        val password = state.password
        if (email.isEmpty() || !email.contains('@') || password.isEmpty()) {
            state = state.copy(errorMessage = "请填写完整的邮箱地址和密码")
            return
        }
        if (state.isConnecting) return
        state = state.copy(isConnecting = true, errorMessage = null, toastMessage = null)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { loadAccount(email, password, state.endpoint.trim()) }
            }
            result.onSuccess { loaded ->
                val signature = signatures[email] ?: prefs.signature(email)
                if (signature.isNotEmpty()) signatures[email] = signature
                prefs.ewsEmail = email
                prefs.ewsEndpoint = loaded.endpoint
                healthMonitor.recordSyncSuccess(email)
                sessions[email] = EwsSession(
                    email = email,
                    endpoint = loaded.endpoint,
                    client = loaded.client,
                    messages = loaded.rows,
                    folders = loaded.folders,
                    totalCount = loaded.inbox.totalCount,
                    unreadCount = loaded.inbox.unreadCount,
                    healthLabel = "在线 · 已同步",
                    healthDetail = "EWS 连接正常，收件箱 ${loaded.inbox.totalCount ?: loaded.rows.size} 封",
                    healthOk = true,
                    lastSyncText = formatTime(System.currentTimeMillis()),
                )
                state = state.copy(
                    isConnecting = false,
                    password = "",
                    errorMessage = null,
                    endpoint = "",
                    signatureText = signature,
                    translationTitle = null,
                    translationText = null,
                )
                val nextSelected = if (sessions.size == 1) email else null
                publish(selectedAccountId = nextSelected)
                state = state.copy(
                    toastMessage = "已连接 Exchange：${loaded.endpoint}" +
                        if (sessions.size > 1) "（已加入统一收件箱）" else "",
                )
            }.onFailure { error ->
                val kind = when (error) {
                    is EwsAuthException -> FailureKind.AUTH
                    is EwsHttpException -> FailureKind.PROTOCOL
                    is EwsTransportException -> FailureKind.NETWORK
                    else -> FailureKind.UNKNOWN
                }
                healthMonitor.recordFailure(email.ifBlank { "ews" }, kind, error.message ?: "unknown")
                state = state.copy(
                    isConnecting = false,
                    errorMessage = describeError(error),
                )
            }
        }
    }

    fun deleteMessage(entry: InboxEntry) {
        val session = sessions[entry.accountEmail] ?: return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { session.client.deleteItems(listOf(entry.row.id), DeleteMode.MoveToDeletedItems) }
            }
            result.onSuccess {
                sessions[entry.accountEmail] = session.copy(
                    messages = session.messages.filterNot { it.id == entry.row.id },
                )
                if (state.translationTitle == entry.row.subject) {
                    state = state.copy(translationTitle = null, translationText = null)
                }
                val undoEntry = undoManager.record("已删除「${entry.row.subject.take(18)}」") {
                    scope.launch {
                        val undone = withContext(Dispatchers.IO) {
                            runCatching { session.client.moveItems(listOf(entry.row.id), "inbox") }
                        }
                        if (undone.isSuccess) {
                            val current = sessions[entry.accountEmail]
                            if (current != null && current.messages.none { it.id == entry.row.id }) {
                                sessions[entry.accountEmail] = current.copy(
                                    messages = listOf(entry.row) + current.messages,
                                )
                            }
                            publish()
                            state = state.copy(toastMessage = "已撤销删除：${entry.row.subject.take(20)}")
                        } else {
                            state = state.copy(toastMessage = "撤销失败：${undone.exceptionOrNull()?.message}")
                        }
                    }
                }
                publish()
                state = state.copy(undoLabel = undoEntry.label, toastMessage = undoEntry.label + "，可点右侧撤销")
            }.onFailure { error ->
                state = state.copy(toastMessage = "删除失败：${error.message}")
            }
        }
    }

    fun undoLastAction() {
        val entry = undoManager.undoLast()
        if (entry == null) {
            state = state.copy(undoLabel = null, toastMessage = "没有可撤销的操作")
        } else {
            state = state.copy(undoLabel = null)
        }
    }

    fun translate(entry: InboxEntry) {
        val session = sessions[entry.accountEmail] ?: return
        if (state.isTranslating) return
        state = state.copy(
            isTranslating = true,
            translationTitle = entry.row.subject,
            translationText = null,
        )
        scope.launch {
            val body = withContext(Dispatchers.IO) {
                runCatching { session.client.getTextBody(entry.row.id) }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: entry.row.preview
            }
            if (body.isBlank()) {
                state = state.copy(isTranslating = false, translationText = "这封邮件没有可翻译的正文")
                return@launch
            }
            val sourceLang = OfflinePhraseTranslator.detectLanguage(body)
            val targetLang = if (sourceLang == "zh") "en" else "zh"
            val translated = translator.translate(body, sourceLang, targetLang)
            val prefix = if (targetLang == "zh") "中文译文（本机离线词表）" else "English (on-device phrase table)"
            state = state.copy(
                isTranslating = false,
                translationTitle = entry.row.subject,
                translationText = "$prefix：\n$translated",
            )
        }
    }

    fun sendMail() {
        val senderEmail = state.selectedAccountId ?: sessions.keys.firstOrNull() ?: run {
            state = state.copy(sendResult = "请先连接 Exchange 账号")
            return
        }
        val session = sessions[senderEmail] ?: run {
            state = state.copy(sendResult = "发件账号未连接")
            return
        }
        if (state.isSending) return
        val recipients = state.sendTo.split(',', ';', ' ')
            .map { it.trim() }
            .filter { it.contains('@') }
        if (recipients.isEmpty() || state.sendSubject.isBlank()) {
            state = state.copy(sendResult = "请填写收件人和主题")
            return
        }
        val bodyHtml = if (state.sendBody.contains('<')) {
            state.sendBody
        } else {
            "<p>${state.sendBody.replace("\n", "<br>")}</p>"
        }
        val plain = sanitizer.toPlainText(bodyHtml)
        val signature = state.signatureText.trim()
        val finalHtml = if (signature.isEmpty()) {
            bodyHtml
        } else {
            bodyHtml + "<br><br><hr><p>" + signature.replace("\n", "<br>") + "</p>"
        }
        state = state.copy(isSending = true, sendResult = null)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val mime = composer.compose(
                        EmailDraft(
                            from = senderEmail,
                            to = recipients,
                            subject = state.sendSubject.trim(),
                            plainText = plain,
                            htmlBody = finalHtml,
                            allowActiveContent = state.allowJs,
                        ),
                    )
                    session.client.sendMime(mime)
                }
            }
            result.onSuccess { messageId ->
                recipients.forEach { reputationStore.recordReplied(it) }
                healthMonitor.recordSyncSuccess(senderEmail)
                publish()
                state = state.copy(
                    isSending = false,
                    sendResult = "已通过 $senderEmail 发送" +
                        (messageId?.let { "（ID: ${it.take(16)}…）" } ?: ""),
                )
            }.onFailure { error ->
                state = state.copy(isSending = false, sendResult = "发送失败：${error.message}")
            }
        }
    }

    fun close() {
        scope.cancel()
    }

    private fun signatureOwner(): String? =
        state.selectedAccountId ?: state.accounts.firstOrNull()?.email ?: state.email.trim().takeIf { it.contains('@') }

    private fun publish(selectedAccountId: String? = state.selectedAccountId) {
        val byAccount = sessions.mapValues { (email, session) ->
            session.messages.mapIndexed { index, row ->
                InboxMessage(
                    accountId = email,
                    messageId = row.id,
                    folderId = "inbox",
                    fromAddress = row.from,
                    subject = row.subject,
                    preview = row.preview,
                    timestampMillis = row.dateMillis ?: (System.currentTimeMillis() - index),
                    isRead = row.isRead,
                    category = row.category,
                )
            }
        }
        val unified = UnifiedInbox().build(
            messagesByAccount = byAccount,
            selectedAccountId = selectedAccountId,
        )
        val rowsByKey = sessions.values.flatMap { session ->
            session.messages.map { row -> (session.email + "|" + row.id) to row }
        }.toMap()
        val entries = unified.messages.mapNotNull { message ->
            rowsByKey[message.accountId + "|" + message.messageId]?.let { InboxEntry(message.accountId, it) }
        }
        val graph = RelationshipGraph()
        sessions.values.forEach { session ->
            session.messages.forEach { row -> graph.addMessage(row.from, listOf(session.email)) }
        }
        val contactNodes = graph.nodes()
            .filter { it.address.isNotBlank() && it.address !in sessions.keys }
            .take(12)
        val contacts = contactNodes.map { node ->
            val score = reputationStore.score(node.address)
            ContactRow(node.address, node.degree, score.score, score.tier)
        }
        val nodeIndex = contactNodes.withIndex().associate { (index, node) -> node.address to index }
        val links = graph.edges()
            .mapNotNull { edge ->
                val a = nodeIndex[edge.a] ?: return@mapNotNull null
                val b = nodeIndex[edge.b] ?: return@mapNotNull null
                a to b
            }
            .take(24)
        val accounts = sessions.values.map { session ->
            AccountUi(
                email = session.email,
                endpoint = session.endpoint,
                folderCount = session.folders.size,
                totalCount = session.totalCount,
                unreadCount = session.unreadCount,
                healthLabel = session.healthLabel,
                healthDetail = session.healthDetail,
                healthOk = session.healthOk,
                lastSyncText = session.lastSyncText,
            )
        }
        state = state.copy(
            accounts = accounts,
            selectedAccountId = selectedAccountId,
            inbox = entries,
            totalUnread = unified.totalUnread,
            contacts = contacts,
            graphNodes = contactNodes.map { it.address to it.degree },
            graphLinks = links,
        )
    }

    private fun loadAccount(email: String, password: String, manualEndpoint: String): LoadedAccount {
        val endpointUrl = manualEndpoint.ifBlank { EwsAutodiscover().discover(email).ewsUrl }
        val ewsClient = EwsClient(EwsEndpoint(endpointUrl), EwsAuth.Basic(email, password))
        val inbox = ewsClient.getFolder("inbox")
        val folders = runCatching { ewsClient.listChildFolders("inbox") }.getOrDefault(emptyList())
        val summaries = ewsClient.findMessages("inbox", maxItems = 30)
        val rows = summaries.map { summary -> toRow(summary) }
        return LoadedAccount(ewsClient, endpointUrl, inbox, folders, rows)
    }

    private fun toRow(summary: EwsMessageSummary): MailRow {
        val from = summary.from.orEmpty()
        val subject = summary.subject.orEmpty().ifBlank { "（无主题）" }
        val preview = summary.preview.orEmpty()
        val categoryResult = classifier.classify(
            MailFeatures(
                fromAddress = from,
                subject = subject,
                bodyText = preview,
                senderIsContact = false,
                senderRepliedBefore = false,
            ),
        )
        val toneResult = analyzer.analyze(subject, preview)
        if (from.isNotBlank()) {
            reputationStore.recordReceived(from)
            val record = reputationStore.get(from)
            if (record != null && record.received >= 3 && !record.isContact) {
                reputationStore.markContact(from)
            }
        }
        return MailRow(
            id = summary.id,
            subject = subject,
            from = from.ifBlank { "未知发件人" },
            dateMillis = summary.dateEpochMillis,
            preview = preview,
            isRead = summary.isRead,
            category = categoryResult.category,
            tone = toneResult.tone,
        )
    }

    private fun describeError(error: Throwable): String = when (error) {
        is EwsAuthException -> "认证失败：账号或密码错误，或服务器未开启 Basic 认证（M365 建议用应用密码 / OAuth）"
        is EwsHttpException -> "Exchange 返回 HTTP ${error.statusCode}，请检查 EWS 地址或网络代理"
        is EwsTransportException -> "网络错误：无法连接 EWS 服务（${error.message}）"
        is EwsException -> error.message ?: "EWS 请求失败"
        else -> error.message ?: "连接失败"
    }

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))

    private data class LoadedAccount(
        val client: EwsClient,
        val endpoint: String,
        val inbox: EwsFolder,
        val folders: List<EwsFolder>,
        val rows: List<MailRow>,
    )

    private data class EwsSession(
        val email: String,
        val endpoint: String,
        val client: EwsClient,
        val messages: List<MailRow>,
        val folders: List<EwsFolder>,
        val totalCount: Int?,
        val unreadCount: Int?,
        val healthLabel: String,
        val healthDetail: String,
        val healthOk: Boolean,
        val lastSyncText: String,
    )
}