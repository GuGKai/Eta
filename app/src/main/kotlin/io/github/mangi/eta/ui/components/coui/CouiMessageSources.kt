package io.github.mangi.eta.ui.components.coui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Item
import com.itos.coui.shape.CouiCapsuleShape
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.chat.openSourceUrl
import io.github.mangi.eta.ui.components.chat.sourceDisplayHost
import io.github.mangi.eta.ui.model.MessageSourceUi
import top.yukonga.miuix.kmp.basic.Icon

/**
 * COUI 版回答底部参考来源胶囊：与 Miuix 版 [io.github.mangi.eta.ui.components.chat.MessageSourcesPill]
 * 同契约（同文案、同点击行为），外观换成 COUI 材质——胶囊底色与建议胶囊
 * [io.github.mangi.eta.ui.components.EtaChoiceChip] 的 COUI 未选中底色一致（浅 5% 黑、深 10% 白），
 * 点击呼出 [CouiSheetPanel] 底部面板列出来源。
 */
@Composable
internal fun CouiMessageSourcesPill(
    messageId: String,
    sources: List<MessageSourceUi>,
    modifier: Modifier = Modifier,
) {
    if (sources.isEmpty()) return
    var showSheet by rememberSaveable(messageId) { mutableStateOf(false) }
    val contentTint = CouiTheme.colorScheme.onSurfaceVariant
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .height(28.dp)
            .clip(CouiCapsuleShape)
            // fork：与建议胶囊 EtaChoiceChip 的 COUI 未选中底色一致（浅 5% 黑、深 10% 白），
            // 原先 containerColor（6% 黑/12% 白）比它深一档，同屏两个胶囊颜色对不上。
            .background(if (CouiTheme.isDark) Color(0x1AFFFFFF) else Color(0x0D000000))
            .couiButtonFeedback(CouiTheme.isDark, interactionSource, true)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) { showSheet = true }
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Language,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = contentTint.copy(alpha = 0.78f),
        )
        CouiText(
            text = stringResource(R.string.chat_sources_pill, sources.size),
            kind = CouiTextKind.GroupFooter,
            color = contentTint,
            maxLines = 1,
        )
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = contentTint.copy(alpha = 0.52f),
        )
    }

    CouiSheetPanel(
        visible = showSheet,
        title = stringResource(R.string.chat_sources_sheet_title, sources.size),
        onDismissRequest = { showSheet = false },
    ) {
        CouiMessageSourcesList(sources = sources)
    }
}

/**
 * 面板正文按 COUI KIT 的行规范排版：KIT [Item]（自带行高、点击反馈与两端留白）+
 * [Divider]（按序号徽标宽度缩进）。不再套一层卡片——面板表面本就是 dialog 白面，
 * 再叠卡只会得到一张白底白卡；行直接铺在面板上才是 KIT 里「面板内列表」的形态。
 */
@Composable
private fun CouiMessageSourcesList(
    sources: List<MessageSourceUi>,
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
    ) {
        sources.forEachIndexed { index, source ->
            if (index > 0) {
                Divider(startIndent = SourceRowDividerStart, endIndent = CouiPageDefaults.rowPadding)
            }
            CouiMessageSourceRow(
                index = index + 1,
                source = source,
                onClick = { openSourceUrl(context, source.url) },
            )
        }
    }
}

@Composable
private fun CouiMessageSourceRow(
    index: Int,
    source: MessageSourceUi,
    onClick: () -> Unit,
) {
    val host = sourceDisplayHost(source.url)
    val title = source.title.ifBlank { host }
    val subtitle = host.takeIf { it.isNotBlank() && !it.equals(title, ignoreCase = true) }
    val summarySlot: (@Composable () -> Unit)? = if (subtitle != null) {
        {
            CouiText(
                text = subtitle,
                kind = CouiTextKind.ItemSummary,
                color = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        null
    }

    Item(
        onClick = onClick,
        icon = {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(CouiTheme.colorScheme.container),
                contentAlignment = Alignment.Center,
            ) {
                CouiText(
                    text = index.toString(),
                    kind = CouiTextKind.ItemSummary,
                    color = CouiTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        },
        summary = summarySlot,
        trailing = {
            CouiSettingsArrow(
                modifier = Modifier.size(width = 12.dp, height = 24.dp),
                back = false,
                color = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
            )
        },
        title = {
            CouiText(
                text = title,
                kind = CouiTextKind.ItemTitle,
                color = CouiTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

/** KIT 行内文字左缘：行内边距 16dp + 徽标 24dp + 徽标间距 16dp = 56dp。 */
private val SourceRowDividerStart = 56.dp
