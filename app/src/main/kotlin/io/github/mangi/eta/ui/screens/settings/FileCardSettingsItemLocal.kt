package io.github.mangi.eta.ui.screens.settings

// fork 挂载点：设置页里的「文件卡片」开关（COUI / MIUIX 双主题同步实现）。
// 上游 SettingsScreen.kt 只在两个主题分支里各留一行调用，开关本身与持久化都不进上游文件。

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageDefaults
import io.github.mangi.eta.R
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.coui.CouiIconDivider
import io.github.mangi.eta.ui.components.coui.CouiSettingsIcon
import io.github.mangi.eta.ui.components.coui.CouiSwitchPreference
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 「文件卡片」开关：默认开，关掉后对话里完全不出现这张卡片。 */
@Composable
internal fun FileCardSettingsItemLocal() {
    val enabled by remember {
        runCatching { SettingsDataStore.fileCardEnabledFlow() }.getOrElse { flowOf(true) }
    }.collectAsState(initial = true)
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.local_file_card_settings_title)
    val onToggle: (Boolean) -> Unit = { value ->
        scope.launch { SettingsDataStore.setFileCardEnabled(value) }
    }
    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> {
            CouiIconDivider()
            val accent = CouiPageDefaults.themeColors().accent
            CouiSwitchPreference(
                title = title,
                checked = enabled,
                onCheckedChange = onToggle,
                icon = { CouiSettingsIcon(Icons.Rounded.Description, accent) },
            )
        }

        AppearanceUiStyle.MIUIX -> {
            SwitchPreference(
                title = title,
                checked = enabled,
                onCheckedChange = onToggle,
                startAction = { FileCardMiuixIcon() },
            )
        }
    }
}

/** MIUIX 侧行首图标：与设置页其他项同一规格（24dp，end 8dp，onBackground）。 */
@Composable
private fun FileCardMiuixIcon() {
    Icon(
        imageVector = Icons.Rounded.Description,
        contentDescription = null,
        modifier = Modifier
            .padding(end = 8.dp)
            .size(24.dp),
        tint = MiuixTheme.colorScheme.onBackground,
    )
}
