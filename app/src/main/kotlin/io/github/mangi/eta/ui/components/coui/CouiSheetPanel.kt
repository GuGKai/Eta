package io.github.mangi.eta.ui.components.coui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme

/**
 * COUI 底部 Sheet 面板的统一外壳：居中标题 + 顶部拖动条，不放操作按钮，
 * 靠下拉、点遮罩或系统返回关闭。用于承载列表、表单这类 Dialog 放不下的长内容。
 *
 * 与 `Dialog` 的两点差异由这里统一抹平，调用方仍然只传 `visible: Boolean`：
 * 1. 库的 `visible` 是宿主持有的 `MutableState<Boolean>`，这里同步内部副本；
 * 2. 面板必须常驻组合才能播完退场动画，所以关闭一律走 [onDismissRequest]，
 *    由调用方把外部状态置为 false，而不是让库自己改 state（否则外部状态不同步、面板会关不掉）。
 *
 * 面板不使用库的模糊材质（`material = null`）：背景直接取不透明 surface 纯色，
 * 既没有整窗 backdrop 录制，也没有离屏层、混色 RenderEffect 与抖动。底图既已不透明，
 * 混色只是把同一个常量色再算一遍，结果仍是单一颜色，没必要付这趟 shader。
 * 边缘的轮廓光不受影响，见 `CouiSheetSurface` 里对 `edge` 的 fork 说明。
 */
@Composable
internal fun CouiSheetPanel(
    visible: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    /** 面板高度占屏幕高度的比例；`null` 表示按内容自适应（库会按内容测量并夹在窗口可见高度内）。 */
    heightFraction: Float? = null,
    /** 正文自带 `LazyColumn` / `verticalScroll` 时必须传 false，避免双层纵向滚动冲突。 */
    scrollableContent: Boolean = true,
    /** 面板内还要打开需要窗口采样的 COUI 菜单时保持 true；普通列表/详情传 false。 */
    recordWindowBackdrop: Boolean = true,
    /** 需要提交动作的面板（如远程模型导入）才传顶部按钮，其余保持无按钮形态。 */
    leadingButton: CouiSheetButton? = null,
    trailingButton: CouiSheetButton? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visibleState = rememberUpdatedState(visible)
    BottomSheet(
        modifier = modifier,
        visible = visibleState,
        onDismissRequest = onDismissRequest,
        dark = CouiTheme.isDark,
        // 关掉库的模糊材质：默认值 `CouiSheetDefaults.material()` 是 blurRadius = 400 的
        // 16 档 Fast Kawase（11 层离屏 + 全窗口分辨率 backdrop 录制），面板每帧还要把内容
        // 录进离屏层再套混色 / 抖动 RenderEffect。实测打开动画单帧 GPU 6.5–9.7ms（峰值 18–20ms），
        // 120Hz 的 8.33ms 预算装不下，帧间隔被拉到 24.9 / 33.2 / 41.2 / 49.5ms，首帧合成 ~56ms。
        // 传 null 后背景走 `drawRect(colors.surface)` 不透明纯色：无整窗采样、无离屏层、无 shader，
        // 面板就是一整块单一颜色的底，轮廓光由库侧独立绘制。
        material = null,
        recordWindowBackdrop = recordWindowBackdrop,
        sheetHeight = heightFraction?.let { LocalConfiguration.current.screenHeightDp.dp * it },
        showDragHandle = true,
        scrollableContent = scrollableContent,
        leadingButton = leadingButton,
        trailingButton = trailingButton,
        titleContent = { CouiText(text = title, kind = CouiTextKind.SheetTitle) },
        content = content,
    )
}
