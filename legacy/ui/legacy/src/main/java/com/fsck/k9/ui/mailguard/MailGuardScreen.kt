package com.fsck.k9.ui.mailguard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.thunderbird.components.ui.bolt.atom.CircularProgressIndicator
import net.thunderbird.components.ui.bolt.atom.DividerHorizontal
import net.thunderbird.components.ui.bolt.atom.Surface
import net.thunderbird.components.ui.bolt.atom.Switch
import net.thunderbird.components.ui.bolt.atom.button.ButtonFilled
import net.thunderbird.components.ui.bolt.atom.button.ButtonFilledTonal
import net.thunderbird.components.ui.bolt.atom.icon.Icon
import net.thunderbird.components.ui.bolt.atom.icon.Icons
import net.thunderbird.components.ui.bolt.atom.text.TextBodyLarge
import net.thunderbird.components.ui.bolt.atom.text.TextBodyMedium
import net.thunderbird.components.ui.bolt.atom.text.TextBodySmall
import net.thunderbird.components.ui.bolt.atom.text.TextLabelMedium
import net.thunderbird.components.ui.bolt.atom.text.TextLabelSmall
import net.thunderbird.components.ui.bolt.atom.text.TextTitleLarge
import net.thunderbird.components.ui.bolt.atom.text.TextTitleMedium
import net.thunderbird.components.ui.bolt.atom.text.TextTitleSmall
import net.thunderbird.components.ui.bolt.atom.textfield.TextFieldOutlined
import net.thunderbird.components.ui.bolt.atom.textfield.TextFieldOutlinedPassword
import net.thunderbird.components.ui.bolt.theme.BoltTheme
import net.thunderbird.mailguard.EmailCategory
import net.thunderbird.mailguard.MailTone
import net.thunderbird.mailguard.ReputationTier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private val HeroStart = Color(0xFF0B1220)
private val HeroMid = Color(0xFF1D4ED8)
private val HeroEnd = Color(0xFF0EA5E9)
private val HeroText = Color(0xFFFFFFFF)
private val HeroSubtle = Color(0xFFBFDBFE)
private val SuccessGreen = Color(0xFF16A34A)
private val WarnAmber = Color(0xFFD97706)
private val DangerRed = Color(0xFFDC2626)

@Composable
fun MailGuardScreen(controller: MailGuardController) {
    val state = controller.state
    val colors = BoltTheme.colors

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            HeroHeader(state)

            if (state.toastMessage != null) {
                BannerCard(
                    text = state.toastMessage,
                    background = colors.secondaryContainer,
                    foreground = colors.onSecondaryContainer,
                    actionLabel = if (state.undoLabel != null) "撤销" else null,
                    onAction = { controller.undoLastAction() },
                )
            }

            EwsAccountSection(controller, state)

            if (state.accounts.isNotEmpty()) {
                AccountSwitcher(controller, state)
            }

            if (state.accounts.isNotEmpty()) {
                InboxSection(controller, state)
            }

            ComposerSection(controller, state)

            PrivacySection(controller, state)

            HealthSection(state)

            if (state.contacts.isNotEmpty()) {
                RelationshipSection(state)
            }

            SignatureSection(controller, state)
        }
    }
}

@Composable
private fun HeroHeader(state: MailGuardUiState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(HeroStart, HeroMid, HeroEnd))),
    ) {
        Column(modifier = Modifier.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Security,
                        contentDescription = null,
                        tint = HeroText,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    TextTitleLarge(text = "Mail Guard", color = HeroText)
                    TextBodySmall(
                        text = "Exchange / EWS · 隐私沙箱 · 本地智能",
                        color = HeroSubtle,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroPill("${state.accounts.size} 个账号")
                HeroPill("${state.inbox.size} 封邮件")
                HeroPill("${state.totalUnread} 未读")
            }
        }
    }
}

@Composable
private fun HeroPill(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x26FFFFFF))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        TextLabelSmall(text = text, color = HeroText)
    }
}

@Composable
private fun BannerCard(
    text: String,
    background: Color,
    foreground: Color,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextBodySmall(
            text = text,
            color = foreground,
            modifier = Modifier.weight(1f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (actionLabel != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(foreground)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                TextLabelMedium(text = actionLabel, color = background)
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        TextTitleSmall(
            text = title,
            color = BoltTheme.colors.primary,
            modifier = Modifier.padding(start = 4.dp),
        )
        if (subtitle != null) {
            TextBodySmall(
                text = subtitle,
                color = BoltTheme.colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 8.dp),
            )
        } else {
            Spacer(modifier = Modifier.height(8.dp))
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = BoltTheme.colors.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun EwsAccountSection(controller: MailGuardController, state: MailGuardUiState) {
    val colors = BoltTheme.colors
    SectionCard(
        title = "Exchange 账号（EWS）",
        subtitle = "可连续添加多个账号；自动发现或手动填端点",
    ) {
        TextFieldOutlined(
            value = state.email,
            onValueChange = controller::updateEmail,
            modifier = Modifier.fillMaxWidth(),
            label = "邮箱地址",
            isEnabled = !state.isConnecting,
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextFieldOutlinedPassword(
            value = state.password,
            onValueChange = controller::updatePassword,
            modifier = Modifier.fillMaxWidth(),
            label = "密码 / 应用密码",
            isEnabled = !state.isConnecting,
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextFieldOutlined(
            value = state.endpoint,
            onValueChange = controller::updateEndpoint,
            modifier = Modifier.fillMaxWidth(),
            label = "EWS 地址（留空自动发现）",
            isEnabled = !state.isConnecting,
        )
        Spacer(modifier = Modifier.height(14.dp))
        ButtonFilled(
            text = if (state.isConnecting) "正在连接 Exchange…" else "添加并同步此账号",
            onClick = controller::connect,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isConnecting,
            icon = if (state.isConnecting) null else Icons.Outlined.Sync,
        )
        if (state.isConnecting) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(10.dp))
                TextBodySmall(text = "正在执行 Autodiscover → GetFolder → FindItem…", color = colors.onSurfaceVariant)
            }
        }
        if (state.errorMessage != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.errorContainer)
                    .padding(12.dp),
            ) {
                TextBodySmall(text = state.errorMessage, color = colors.onErrorContainer)
            }
        }
    }
}

@Composable
private fun AccountSwitcher(controller: MailGuardController, state: MailGuardUiState) {
    val colors = BoltTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        TextLabelMedium(
            text = "收件箱视图",
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                text = "统一收件箱",
                selected = state.selectedAccountId == null,
                onClick = { controller.selectAccount(null) },
            )
            state.accounts.forEach { account ->
                FilterChip(
                    text = account.email,
                    selected = state.selectedAccountId == account.email,
                    onClick = { controller.selectAccount(account.email) },
                )
            }
        }
    }
}

@Composable
private fun FilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = BoltTheme.colors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.primary else colors.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        TextLabelMedium(
            text = text,
            color = if (selected) colors.onPrimary else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InboxSection(controller: MailGuardController, state: MailGuardUiState) {
    val colors = BoltTheme.colors
    val title = state.selectedAccountId?.let { "收件箱 · $it" } ?: "统一收件箱 · 全部账号"
    val selectedAccount = state.accounts.firstOrNull { it.email == state.selectedAccountId }
    val subtitle = selectedAccount?.let {
            "共 ${it.totalCount ?: 0} 封 · 未读 ${it.unreadCount ?: 0} · 子文件夹 ${it.folderCount} 个"
        } ?: "汇总 ${state.accounts.size} 个账号 · 未读 ${state.totalUnread} · 删除可撤销"
    SectionCard(title = title, subtitle = subtitle) {
        if (state.inbox.isEmpty()) {
            TextBodySmall(text = "当前视图没有邮件", color = colors.onSurfaceVariant)
        }
        state.inbox.forEachIndexed { index, entry ->
            if (index > 0) {
                DividerHorizontal(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
            MessageRow(controller = controller, entry = entry)
        }
        if (state.translationTitle != null || state.translationText != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.tertiaryContainer)
                    .padding(12.dp),
            ) {
                Column {
                    TextTitleSmall(
                        text = "翻译 · ${state.translationTitle.orEmpty()}",
                        color = colors.onTertiaryContainer,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (state.isTranslating) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            TextBodySmall(text = "正在拉取正文并翻译…", color = colors.onTertiaryContainer)
                        }
                    } else {
                        TextBodySmall(
                            text = state.translationText.orEmpty(),
                            color = colors.onTertiaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageRow(controller: MailGuardController, entry: InboxEntry) {
    val colors = BoltTheme.colors
    val row = entry.row
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (row.isRead) colors.outline else colors.primary),
            )
            Spacer(modifier = Modifier.width(10.dp))
            TextTitleMedium(
                text = row.subject,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(8.dp))
            TextLabelSmall(text = formatRowDate(row.dateMillis), color = colors.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.secondaryContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                TextLabelSmall(
                    text = entry.accountEmail,
                    color = colors.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            TextBodySmall(
                text = row.from,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (row.preview.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            TextBodySmall(
                text = row.preview,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryChip(row.category)
            Spacer(modifier = Modifier.width(6.dp))
            ToneChip(row.tone)
            Spacer(modifier = Modifier.weight(1f))
            ActionPill(
                text = if (state_Translating(controller, entry)) "翻译中…" else "翻译全文",
                onClick = { controller.translate(entry) },
            )
            Spacer(modifier = Modifier.width(6.dp))
            ActionPill(text = "删除", accent = DangerRed, onClick = { controller.deleteMessage(entry) })
        }
    }
}

private fun state_Translating(controller: MailGuardController, entry: InboxEntry): Boolean =
    controller.state.isTranslating && controller.state.translationTitle == entry.row.subject

@Composable
private fun CategoryChip(category: EmailCategory) {
    val colors = BoltTheme.colors
    val (label, bg, fg) = when (category) {
        EmailCategory.PERSONAL -> Triple("熟人", colors.primaryContainer, colors.onPrimaryContainer)
        EmailCategory.MARKETING -> Triple("营销", colors.tertiaryContainer, colors.onTertiaryContainer)
        EmailCategory.BILL -> Triple("账单", colors.secondaryContainer, colors.onSecondaryContainer)
        EmailCategory.NOTIFICATION -> Triple("通知", colors.surfaceContainerHighest, colors.onSurfaceVariant)
        EmailCategory.NEWSLETTER -> Triple("订阅", colors.tertiaryContainer, colors.onTertiaryContainer)
        EmailCategory.UNKNOWN -> Triple("未分类", colors.surfaceContainerHighest, colors.onSurfaceVariant)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        TextLabelSmall(text = label, color = fg)
    }
}

@Composable
private fun ToneChip(tone: MailTone) {
    val colors = BoltTheme.colors
    val (label, bg, fg) = when (tone) {
        MailTone.URGENT -> Triple("紧急", colors.errorContainer, colors.onErrorContainer)
        MailTone.NEGATIVE -> Triple("负面", colors.errorContainer, colors.onErrorContainer)
        MailTone.NOTIFICATION -> Triple("通知", colors.surfaceContainerHighest, colors.onSurfaceVariant)
        MailTone.POSITIVE -> Triple("积极", colors.primaryContainer, colors.onPrimaryContainer)
        MailTone.NEUTRAL -> Triple("平和", colors.surfaceContainerHighest, colors.onSurfaceVariant)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        TextLabelSmall(text = label, color = fg)
    }
}

@Composable
private fun ActionPill(text: String, accent: Color? = null, onClick: () -> Unit) {
    val colors = BoltTheme.colors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(colors.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        TextLabelMedium(text = text, color = accent ?: colors.primary)
    }
}

@Composable
private fun ComposerSection(controller: MailGuardController, state: MailGuardUiState) {
    val colors = BoltTheme.colors
    val senderEmail = state.selectedAccountId ?: state.accounts.firstOrNull()?.email
    SectionCard(
        title = "发送邮件（HTML / 脚本）",
        subtitle = "通过 EWS SendMime 发送；可保留 <script> 与事件属性",
    ) {
        TextBodySmall(
            text = "发件账号：${senderEmail ?: "未连接（请先添加 EWS 账号）"}",
            color = colors.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextFieldOutlined(
            value = state.sendTo,
            onValueChange = controller::updateSendTo,
            modifier = Modifier.fillMaxWidth(),
            label = "收件人（逗号分隔）",
            isEnabled = !state.isSending,
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextFieldOutlined(
            value = state.sendSubject,
            onValueChange = controller::updateSendSubject,
            modifier = Modifier.fillMaxWidth(),
            label = "主题",
            isEnabled = !state.isSending,
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextFieldOutlined(
            value = state.sendBody,
            onValueChange = controller::updateSendBody,
            modifier = Modifier.fillMaxWidth(),
            label = "正文（支持 HTML 源码）",
            isEnabled = !state.isSending,
            isSingleLine = false,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                TextBodyMedium(text = "允许脚本内容", color = colors.onSurface)
                TextBodySmall(
                    text = "关闭时自动移除 <script>、on* 事件和 javascript: 链接",
                    color = colors.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.allowJs,
                onCheckedChange = controller::updateAllowJs,
                enabled = !state.isSending,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        ButtonFilledTonal(
            text = if (state.isSending) "正在发送…" else "通过 EWS 发送",
            onClick = controller::sendMail,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isSending && state.accounts.isNotEmpty(),
        )
        if (state.sendResult != null) {
            Spacer(modifier = Modifier.height(10.dp))
            TextBodySmall(text = state.sendResult, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun PrivacySection(controller: MailGuardController, state: MailGuardUiState) {
    SectionCard(
        title = "隐私与渲染",
        subtitle = "全部在本机处理，配置即时生效",
    ) {
        ToggleRow(
            title = "阅读器 HTML 清洗管线",
            description = "CSS 沙箱：拦截 position:fixed、追踪背景图、危险内联样式",
            checked = state.sanitizeReader,
            onCheckedChange = controller::updateSanitizeReader,
        )
        DividerHorizontal(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        ToggleRow(
            title = "拦截追踪像素",
            description = "1×1 像素与已知跟踪域名替换为占位图，不发起请求",
            checked = state.blockTrackers,
            onCheckedChange = controller::updateBlockTrackers,
        )
        DividerHorizontal(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        ToggleRow(
            title = "外部资源按需加载",
            description = "默认阻止远程图片/样式，点击“显示图片”后仅本次放行",
            checked = state.cssSandbox,
            onCheckedChange = controller::updateCssSandbox,
        )
        DividerHorizontal(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        ToggleRow(
            title = "新邮件智能降噪",
            description = "营销、账单类邮件静默处理，熟人与重要邮件才提醒",
            checked = state.noiseReduction,
            onCheckedChange = controller::updateNoiseReduction,
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = BoltTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            TextBodyLarge(text = title, color = colors.onSurface)
            Spacer(modifier = Modifier.height(2.dp))
            TextBodySmall(text = description, color = colors.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun HealthSection(state: MailGuardUiState) {
    val colors = BoltTheme.colors
    SectionCard(
        title = "账号状态面板",
        subtitle = "每个账号的掉线、认证失败与最近同步",
    ) {
        if (state.accounts.isEmpty()) {
            TextBodySmall(text = "尚未连接账号", color = colors.onSurfaceVariant)
        }
        state.accounts.forEachIndexed { index, account ->
            if (index > 0) {
                DividerHorizontal(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(if (account.healthOk) SuccessGreen else WarnAmber),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    TextTitleMedium(text = account.email, color = colors.onSurface)
                    TextBodySmall(text = account.healthLabel, color = colors.onSurfaceVariant)
                    TextBodySmall(text = account.healthDetail, color = colors.onSurfaceVariant)
                    if (account.lastSyncText.isNotBlank()) {
                        TextLabelSmall(
                            text = "最近同步：${account.lastSyncText}",
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RelationshipSection(state: MailGuardUiState) {
    val colors = BoltTheme.colors
    SectionCard(
        title = "邮件关系图谱",
        subtitle = "圆点为联系人，连线为往来关系；下方为信誉分",
    ) {
        RelationshipGraphView(nodes = state.graphNodes, links = state.graphLinks)
        Spacer(modifier = Modifier.height(14.dp))
        state.contacts.forEachIndexed { index, contact ->
            if (index > 0) {
                Spacer(modifier = Modifier.height(10.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    TextLabelMedium(
                        text = contact.address.take(1).uppercase(),
                        color = colors.onPrimaryContainer,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    TextBodyMedium(
                        text = contact.address,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextBodySmall(
                        text = "往来 ${contact.degree} 封 · 信誉分 ${contact.score}",
                        color = colors.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                TierChip(contact.tier)
            }
        }
    }
}

@Composable
private fun RelationshipGraphView(nodes: List<Pair<String, Int>>, links: List<Pair<Int, Int>>) {
    val nodeColor = BoltTheme.colors.primary
    val edgeColor = BoltTheme.colors.outlineVariant
    val backgroundColor = BoltTheme.colors.surfaceContainerHigh
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(backgroundColor),
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(14.dp)) {
            val count = nodes.size
            if (count == 0) return@Canvas
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = minOf(size.width, size.height) * 0.36f
            val positions = nodes.indices.map { index ->
                val angle = (2.0 * Math.PI * index / count).toFloat() - (Math.PI / 2).toFloat()
                Offset(center.x + radius * cos(angle), center.y + radius * sin(angle))
            }
            links.forEach { link ->
                val a = positions.getOrNull(link.first) ?: return@forEach
                val b = positions.getOrNull(link.second) ?: return@forEach
                drawLine(color = edgeColor, start = a, end = b, strokeWidth = 3f)
            }
            drawCircle(color = nodeColor.copy(alpha = 0.18f), radius = 22f, center = center)
            drawCircle(color = nodeColor, radius = 9f, center = center)
            positions.forEachIndexed { index, position ->
                val degree = nodes[index].second
                val nodeRadius = 9f + minOf(degree, 5) * 2.4f
                drawCircle(color = nodeColor.copy(alpha = 0.25f), radius = nodeRadius + 5f, center = position)
                drawCircle(color = nodeColor, radius = nodeRadius, center = position)
                drawCircle(color = Color.White.copy(alpha = 0.9f), radius = nodeRadius * 0.42f, center = position)
            }
        }
    }
}

@Composable
private fun TierChip(tier: ReputationTier) {
    val colors = BoltTheme.colors
    val (label, bg, fg) = when (tier) {
        ReputationTier.TRUSTED -> Triple("可信", colors.primaryContainer, colors.onPrimaryContainer)
        ReputationTier.KNOWN -> Triple("熟悉", colors.secondaryContainer, colors.onSecondaryContainer)
        ReputationTier.NEUTRAL -> Triple("中性", colors.surfaceContainerHighest, colors.onSurfaceVariant)
        ReputationTier.SUSPICIOUS -> Triple("可疑", colors.errorContainer, colors.onErrorContainer)
        ReputationTier.UNKNOWN -> Triple("陌生", colors.surfaceContainerHighest, colors.onSurfaceVariant)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        TextLabelSmall(text = label, color = fg)
    }
}

@Composable
private fun SignatureSection(controller: MailGuardController, state: MailGuardUiState) {
    val colors = BoltTheme.colors
    val owner = state.selectedAccountId ?: state.accounts.firstOrNull()?.email
    SectionCard(
        title = "多账号签名",
        subtitle = "每个账号独立保存，发送时自动追加到正文末尾",
    ) {
        TextBodySmall(
            text = "当前编辑账号：${owner ?: "未连接"}" +
                if (state.selectedAccountId == null && state.accounts.size > 1) "（在上方切换单个账号可编辑各自签名）" else "",
            color = colors.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextFieldOutlined(
            value = state.signatureText,
            onValueChange = controller::updateSignature,
            modifier = Modifier.fillMaxWidth(),
            label = "签名内容（纯文本 / HTML）",
            isSingleLine = false,
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextBodySmall(
            text = when {
                owner == null -> "连接账号后可设置签名"
                state.signatureText.isBlank() -> "当前账号未设置签名"
                else -> "签名已自动保存到 $owner"
            },
            color = colors.onSurfaceVariant,
        )
    }
}

private fun formatRowDate(millis: Long?): String {
    if (millis == null) return ""
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}