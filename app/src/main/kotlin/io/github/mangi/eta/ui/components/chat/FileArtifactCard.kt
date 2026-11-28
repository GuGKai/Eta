package io.github.mangi.eta.ui.components.chat

// fork 挂载点：AI 回答末尾的文件卡片（正文推导 + `present_deliverables` 声明两条来源）。
// 上游 ChatMessageItem.kt 只留一行调用；推导在 FileArtifactDeriverLocal，声明在 PresentDeliverablesLocal，
// 打开/定位在 FileArtifactActionsLocal。
//
// COUI 侧走 COUI kit 的 Group / Item / Divider（配色全部取自 CouiPageDefaults.themeColors()，
// 不再手写 clip + 硬编码底色 + 描边）；MIUIX 侧保持原有的手写 squircle 卡片，两套互不引用。

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.CouiPageColors
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import io.github.mangi.eta.R
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.LocalChatImagePreviewer
import io.github.mangi.eta.ui.components.coui.CouiIcon
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 折叠前最多显示的行数。 */
private const val FileArtifactCollapsedRows = 4

/** 卡片行左侧图标尺寸；COUI 的行分隔缩进也按它算。 */
private val FileArtifactIconSize = 40.dp

/** COUI 行分隔缩进：16（rowPadding）+ 40（图标）+ 16（iconSpacing）。 */
private val CouiRowDividerIndent =
    CouiPageDefaults.rowPadding + FileArtifactIconSize + CouiPageDefaults.iconSpacing

private val VideoExtensions = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "flv", "3gp")

/**
 * 文件卡片槽位：接在提问卡片之后、建议 chips 之前。
 *
 * [declared] 非 null 时以声明为准（哪怕空列表：不出卡，也不回退正文推导）；
 * null 时退回正文推导。开关关闭、流式中或最终为空都不占任何布局高度。
 */
@Composable
internal fun FileArtifactCardSlot(
    messageId: String,
    content: String,
    isStreaming: Boolean,
    declared: List<FileArtifactUi>? = null,
    modifier: Modifier = Modifier,
) {
    val enabledFlow = remember {
        // 单测/预览里 SettingsDataStore 可能还没 init，取不到就按默认开处理。
        runCatching { SettingsDataStore.fileCardEnabledFlow() }.getOrElse { flowOf(true) }
    }
    val enabled by enabledFlow.collectAsState(initial = true)
    if (!enabled || isStreaming) return
    if (declared == null && content.isBlank()) return
    val derived by produceState(
        initialValue = emptyList<FileArtifactUi>(),
        key1 = content,
        key2 = declared,
    ) {
        // 本轮有声明时正文推导整体关闭。
        value = if (declared != null) emptyList() else FileArtifactDeriverLocal.derive(content)
    }
    val artifacts = declared ?: derived
    if (artifacts.isEmpty()) return
    FileArtifactCard(
        artifacts = artifacts,
        declared = declared != null,
        stateKey = messageId,
        modifier = modifier,
    )
}

@Composable
private fun FileArtifactCard(
    artifacts: List<FileArtifactUi>,
    declared: Boolean,
    stateKey: String,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(stateKey) { mutableStateOf(false) }
    val collapsible = artifacts.size > FileArtifactCollapsedRows
    val visibleRows = if (expanded || !collapsible) artifacts else artifacts.take(FileArtifactCollapsedRows)
    // 单个文件/目录不显示标题行；多个才区分来源（声明 vs 正文推导）。
    val title = if (artifacts.size > 1) {
        stringResource(
            if (declared) R.string.local_file_card_title_delivered else R.string.local_file_card_title,
            artifacts.size,
        )
    } else {
        null
    }
    val onToggle: () -> Unit = { expanded = !expanded }
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiFileArtifactCard(
            artifacts = artifacts,
            visibleRows = visibleRows,
            title = title,
            expanded = expanded,
            collapsible = collapsible,
            onToggle = onToggle,
            modifier = modifier,
        )
    } else {
        MiuixFileArtifactCard(
            artifacts = artifacts,
            visibleRows = visibleRows,
            title = title,
            expanded = expanded,
            collapsible = collapsible,
            onToggle = onToggle,
            modifier = modifier,
        )
    }
}

// ── COUI 分支（COUI kit 规范实现） ──────────────────────────────────────

@Composable
private fun CouiFileArtifactCard(
    artifacts: List<FileArtifactUi>,
    visibleRows: List<FileArtifactUi>,
    title: String?,
    expanded: Boolean,
    collapsible: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 与提问卡同一套处理：浅色用 5% 半透明黑避免与会话背景撞色，深色用合成实色
    // 对齐设置页列表；horizontalMargin=0 让卡片与回答正文同宽（正文列自带 20dp）。
    val dark = CouiTheme.isDark
    val baseColors = CouiPageDefaults.themeColors(dark)
    val cardColor = if (dark) {
        baseColors.card.compositeOver(baseColors.background)
    } else {
        Color(0x0D000000)
    }
    val colors = baseColors.copy(card = cardColor)
    Group(modifier = modifier, title = title, colors = colors, horizontalMargin = 0.dp) {
        visibleRows.forEachIndexed { index, artifact ->
            if (index > 0) {
                Divider(
                    startIndent = CouiRowDividerIndent,
                    endIndent = CouiPageDefaults.rowPadding,
                    color = colors.divider,
                )
            }
            CouiFileArtifactRow(artifact = artifact, colors = colors)
        }
        if (collapsible) {
            Divider(
                startIndent = CouiRowDividerIndent,
                endIndent = CouiPageDefaults.rowPadding,
                color = colors.divider,
            )
            // 折叠/展开也走一个无图标 Item（自带 couiButtonFeedback 按压反馈）。
            Item(
                onClick = onToggle,
                title = {
                    CouiText(
                        text = if (expanded) {
                            stringResource(R.string.local_file_card_collapse)
                        } else {
                            stringResource(R.string.local_file_card_expand_all, artifacts.size)
                        },
                        kind = CouiTextKind.ItemValue,
                        color = colors.accent,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                },
            )
        }
    }
}

@Composable
private fun CouiFileArtifactRow(artifact: FileArtifactUi, colors: CouiPageColors) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val previewer = LocalChatImagePreviewer.current
    val openLocationLabel = stringResource(R.string.local_file_card_open_location)
    val subtitle = fileArtifactSubtitle(artifact)
    val onOpen: () -> Unit = {
        if (artifact.isImage && previewer != null) {
            previewer.open(
                images = listOf(artifact.path),
                initialIndex = 0,
                groupKey = "file-artifact:${artifact.path}",
            )
        } else {
            // 目录在动作层直接走「打开所在位置」。
            scope.launch { FileArtifactActionsLocal.openFile(context, artifact) }
        }
    }
    Item(
        iconSize = FileArtifactIconSize,
        icon = { CouiFileArtifactThumb(artifact = artifact, accent = colors.accent) },
        title = {
            CouiText(
                text = artifact.name,
                kind = CouiTextKind.ItemTitle,
                color = colors.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        summary = {
            CouiText(
                text = subtitle,
                kind = CouiTextKind.ItemSummary,
                color = colors.summary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailing = {
            // 目录点整行就是打开所在位置，行尾不再重复放同一个按钮。
            if (!artifact.isDirectory) {
                val onReveal: () -> Unit = {
                    scope.launch { FileArtifactActionsLocal.reveal(context, artifact) }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClickLabel = openLocationLabel, onClick = onReveal),
                    contentAlignment = Alignment.Center,
                ) {
                    CouiIcon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = openLocationLabel,
                        modifier = Modifier.size(20.dp),
                        tint = colors.summary,
                    )
                }
            }
        },
        onClick = onOpen,
    )
}

@Composable
private fun CouiFileArtifactThumb(artifact: FileArtifactUi, accent: Color) {
    val shape = RoundedCornerShape(10.dp)
    val bitmap = if (artifact.isImage) {
        rememberChatImageBitmap(artifact.path, maxDimensionPx = 160)
    } else {
        null
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(accent.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            CouiIcon(
                imageVector = fileArtifactIcon(artifact),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = accent,
            )
        }
    }
}

// ── MIUIX 分支（保持改造前的实现，不引用任何 COUI 组件） ──────────────────

@Composable
private fun MiuixFileArtifactCard(
    artifacts: List<FileArtifactUi>,
    visibleRows: List<FileArtifactUi>,
    title: String?,
    expanded: Boolean,
    collapsible: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaceColor = MiuixTheme.colorScheme.surfaceContainerHigh
    val accent = MiuixTheme.colorScheme.primary
    val titleColor = MiuixTheme.colorScheme.onSurface
    val summaryColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(
        modifier = modifier
            .fillMaxWidth()
            .squircleSurface(color = surfaceColor, cornerRadius = 18.dp)
            .squircleBorder(0.75.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.45f), 18.dp),
    ) {
        if (title != null) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = titleColor,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp),
            )
        }
        visibleRows.forEachIndexed { index, artifact ->
            if (index > 0 || artifacts.size > 1) {
                MiuixFileArtifactDivider(color = summaryColor.copy(alpha = 0.12f))
            }
            MiuixFileArtifactRow(
                artifact = artifact,
                titleColor = titleColor,
                summaryColor = summaryColor,
                accent = accent,
            )
        }
        if (collapsible) {
            MiuixFileArtifactDivider(color = summaryColor.copy(alpha = 0.12f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle() }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (expanded) {
                        stringResource(R.string.local_file_card_collapse)
                    } else {
                        stringResource(R.string.local_file_card_expand_all, artifacts.size)
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = accent,
                )
            }
        }
    }
}

@Composable
private fun MiuixFileArtifactDivider(color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 62.dp, end = 12.dp)
            .height(0.5.dp)
            .background(color),
    )
}

@Composable
private fun MiuixFileArtifactRow(
    artifact: FileArtifactUi,
    titleColor: Color,
    summaryColor: Color,
    accent: Color,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val previewer = LocalChatImagePreviewer.current
    val openLocationLabel = stringResource(R.string.local_file_card_open_location)
    val openLabel = stringResource(R.string.local_file_card_open)
    val openRow: () -> Unit = {
        if (artifact.isImage && previewer != null) {
            previewer.open(
                images = listOf(artifact.path),
                initialIndex = 0,
                groupKey = "file-artifact:${artifact.path}",
            )
        } else {
            scope.launch { FileArtifactActionsLocal.openFile(context, artifact) }
        }
    }
    val openLocation: () -> Unit = {
        scope.launch { FileArtifactActionsLocal.reveal(context, artifact) }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = openLabel, onClick = openRow)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiuixFileArtifactThumb(artifact = artifact, accent = accent)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artifact.name,
                fontSize = 14.sp,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = fileArtifactSubtitle(artifact),
                fontSize = 12.sp,
                color = summaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = openLocationLabel, onClick = openLocation),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = openLocationLabel,
                tint = summaryColor,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun MiuixFileArtifactThumb(artifact: FileArtifactUi, accent: Color) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(shape)
            .background(accent.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center,
    ) {
        if (artifact.isImage) {
            val bitmap = rememberChatImageBitmap(artifact.path, maxDimensionPx = 160)
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Image,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Icon(
                imageVector = fileArtifactIcon(artifact),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

// ── 两条来源共用的展示细节 ─────────────────────────────────────────────

/** 副标题：声明给的说明优先；目录显示条目数，文件显示「类型 · 大小」。 */
@Composable
private fun fileArtifactSubtitle(artifact: FileArtifactUi): String {
    val description = artifact.description
    if (!description.isNullOrBlank()) return description
    if (artifact.isDirectory) {
        val folder = stringResource(R.string.local_file_card_kind_folder)
        val childCount by produceState<Int?>(initialValue = null, key1 = artifact.path) {
            value = withContext(Dispatchers.IO) {
                PresentDeliverablesLocal.countFolderChildren(artifact.path)
            }
        }
        val count = childCount
        return if (count == null) folder else "$folder · ${stringResource(R.string.local_file_card_folder_items, count)}"
    }
    val typeLabel = if (artifact.extension.isNotBlank()) {
        artifact.extension.uppercase(Locale.ROOT)
    } else {
        stringResource(R.string.local_file_card_kind_file)
    }
    return "$typeLabel · ${formatFileArtifactSize(artifact.sizeBytes)}"
}

private fun fileArtifactIcon(artifact: FileArtifactUi): ImageVector = when {
    artifact.isDirectory -> Icons.Rounded.Folder
    artifact.isImage -> Icons.Rounded.Image
    artifact.extension == "pdf" -> Icons.Rounded.PictureAsPdf
    artifact.extension in VideoExtensions -> Icons.Rounded.Movie
    else -> Icons.Rounded.Description
}

/** 「PDF · 2.3 MB」这类副标题里的大小；单位本身不翻译。 */
private fun formatFileArtifactSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024 -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / mb)
        else -> String.format(Locale.US, "%.2f GB", bytes / gb)
    }
}
