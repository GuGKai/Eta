package io.github.mangi.eta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.chat.AgentTimelineEntry
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi

// fork 本地新增：底部跟随/滚动指示器调参与组件、首行文字探测、时间线缓存。

// 键盘抬升用更快的一套位移：系统键盘弹起约 0.25s 走完全程，正文要贴着输入框一起上去，
// 不能沿用流式跟底那套「慢慢追持续增长文字」的曲线（原地 0.5s 左右才收口，观感迟钝）。
internal const val KEYBOARD_LIFT_RESPONSE_SECONDS = 0.06f

internal const val KEYBOARD_LIFT_MAX_SPEED_DP_PER_SECOND = 2000f

// 停靠后正文首行与顶栏底边的缝：0 就是贴死顶栏，这里按用户指定整体下移 15dp。
// 落点 target、守卫门槛、历史落点三处共用它，改一处即全局一致。
internal val DockGap = 15.dp

// 提前量：守卫比落点早这么多就冻结跟底，用来吃掉「一帧测量滞后 + 一帧跟底位移」。
// 必须小于一个正文行高，否则矮正文会被误判成需要停靠。
internal val DockLookahead = 16.dp

// 列表内容顶部内边距（顶栏高度之外的额外留白）。
internal val ChatTopContentPadding = 14.dp

// 回答条目自身的上下内边距：与 ChatMessageItem 里回答列的 padding(vertical = 8.dp) 必须一致，
// 历史会话首帧落点用它把「条目顶」换算成「首行文本顶」。
internal val AnswerBodyTopInset = 8.dp

// （落点容差已并入 DOCK_FOLLOW 的逐帧闭环：|delta| <= 1px 即视为贴住，不再需要单独的常量。）
// 首行字顶的经验值（dp）：条目顶到首行墨迹上沿。实测在 15 次打开里稳定为 9dp
// （20sp 标题与 16sp 正文同值），把它算进首帧落点，第一帧就贴住目标线，
// 一次 scrollBy 都不用做——滚动修正本身是一次可见位移，能省则省。
// 首行字顶到条目顶的距离（dp）。以前写的 9dp 是估的，20261123 的日志反算出来不对：
// off=56 时首行稳定在 414、目标 428，差 14px，说明实际约 11.5dp。落点整体偏上就是这个少吃掉的 14px。
internal val LandingInkTopEstimate = 11.5.dp

/**
 * 首个 markdown 块的「首行」是不是文字：段落和标题算文字，能靠条目 index 预定位；
 * 代码块、表格、引用、图片、公式、列表的首行各有固定版式（有的根本不是文字），
 * 预定位不成立，直接走原来的逐帧探测。
 */
internal fun firstMarkdownBlockIsText(content: String): Boolean {
    val text = content.trimStart()
    if (text.isEmpty()) return false
    if (text.startsWith("#")) {
        val level = text.takeWhile { it == '#' }.length
        // ATX 标题最多 6 级，且 # 之后必须是空格或行尾；否则只是段落里的普通 #。
        val next = text.getOrNull(level)
        return level in 1..6 && (next == null || next == ' ' || next == '\t')
    }
    return when {
        text.startsWith("```") -> false
        text.startsWith("|") -> false
        text.startsWith(">") -> false
        text.startsWith("![") -> false
        text.startsWith("$$") -> false
        text.startsWith("- ") || text.startsWith("* ") || text.startsWith("+ ") -> false
        Regex("^\\d+\\.\\s").containsMatchIn(text) -> false
        else -> true
    }
}

// 历史落点改成首行基准后的探测帧数（约 0.3 秒）：首块是代码/表格/引用时
// 永远量不到首行字顶，等够这些帧就退回结构落点，不要一直挂在这里。
internal const val SnapFirstLineProbeFrames = 20

// 首行闭环的总帧预算（约 1 秒）：历史打开本身是瞬移，够用即可。
internal const val SnapFirstLineFrameBudget = 60

// 自己发的消息气泡在条目内部的上边距：回溯落点要把它吃掉，气泡才是「贴着顶栏」。
internal val UserBubbleTopInset = 8.dp

// 停靠收尾曲线：速度 ∝ 剩余距离^0.75。
//
// 旧写法是「定时间常数的指数缓出」（0.085 秒）：每帧吃掉 18% 的剩余距离，
// 于是前几帧一次挪几十上百像素，真正的减速只发生在最后一两帧 —— 观感是「冲上去撞停」。
// 现在改成速度随距离一起衰减：越近越慢，落点处速度自然归零；
// 全程是一条连续的曲线，没有接缝，也没有「先快后突然一顿」的断点。
internal const val DockLandingSpeedExponent = 0.75f

// 速度系数（px^(1-p)/s）：240px 处约 1100px/s，最后 240px 大约 0.55 秒磨到位。
internal const val DockLandingSpeedCoefficient = 18f

/** 停靠时还剩 [deltaPx] 像素这一刻该用的滚动速度（px/s）；到落点为 0。 */
internal fun dockLandingSpeedPxPerSecond(deltaPx: Float): Float {
    if (deltaPx <= 0f) return 0f
    return DockLandingSpeedCoefficient * deltaPx.pow(DockLandingSpeedExponent)
}

// 停靠收口的一次对齐阈值（px）：残差小于它就一次 scrollBy 到位，不再逐帧微调。
// 列表滚动是整像素的，残差不到 1px 时「向上 1px / 向下 1px」会逐帧交替，
// 看上去就是整段正文高频上下抽动。
internal const val DockSnapPx = 3f

// 到线容差（px）：跟底的限位把首行挡在落点前不足这么多像素时，直接算「已到线」交给停靠。
// 限位本身保证首行不会被推过落点，这个容差只为吃掉整像素取整、测量死区与浮点误差留下的
// 一两像素差 —— 否则守卫永远等不到 firstLineY <= 落点，表现为「一路跟到底、完全不停靠」。
internal const val DockArrivalEpsilonPx = 2f

/**
 * 跟底步长限位：把一步位移夹在「正文首行到落点还剩多少距离」之内。
 *
 * 跟底引擎原本只知道「底部要贴视口底」，不知道顶部还有一个落点：它每推一帧，首行就可能
 * 冲过落点一截；等守卫读到（首行测量天然滞后一帧）再把滚动权交给停靠，停靠只能往回拉，
 * 屏幕上就是「先冲过去一点、再被拽回来」。这里给跟底加一条硬上限：首行到线只剩 5px，
 * 这一帧最多滚 5px，物理上冲不过去。
 *
 * 「上限用滞后的测量也安全」：滞后值总是在滚动之前量的，比真实位置更靠下，允许的距离偏大；
 * 配合每帧重新测量，误差逐帧收敛，不会累积成过冲。
 *
 * @param stepPx 跟底曲线算出的这一帧位移（>0 表示向上滚，即内容向上移动）
 * @param dockHeadroomPx 首行到落点还剩多少像素；null 表示当前没有停靠落点约束
 */
internal fun clampBottomFollowStep(stepPx: Float, dockHeadroomPx: Float?): Float {
    if (stepPx <= 0f) return 0f
    if (dockHeadroomPx == null) return stepPx
    if (dockHeadroomPx <= 0f) return 0f
    return min(stepPx, dockHeadroomPx)
}

// 跟底弹簧的角频率（rad/s）：曲线形状取自思考链折叠展开动画
// （AgentWorkProcess 的 ExpandDownEnter / CollapseUpExit 用
// spring(Spring.StiffnessMediumLow, DampingRatioNoBouncy)，ω = √400 = 20）。
// 但跟底不是「从静止到静止」的一次行程，而是持续注入位移的稳态跟随：
// 此时观感只由稳态滞后 2v/ω 决定。ω=20 时实测出字 600px/s 只落后 60～80px（≈15～20dp），
// 屏幕上看着就是「贴死、没曲线」。降到 10 后滞后翻到 120～160px（≈30～40dp），
// 起步约 100ms、收尾约 300ms，加减速才看得出来。
internal const val BottomFollowSpringOmega = 10f

// 阻尼比 1 = 临界阻尼：位移单调收敛、不过冲、不反弹（对应 DampingRatioNoBouncy）。
internal const val BottomFollowSpringDampingRatio = 1f

// 弹簧积分的子步长上限（秒）：ω·dt 越小越稳，20 × 1/120 ≈ 0.17 足够。
internal const val BottomFollowSpringMaxSubstepSeconds = 1f / 120f

// 一帧最多切几个子步：帧时长本身已被 0.05 秒夹住，7～8 个足够覆盖。
internal const val BottomFollowSpringMaxSubsteps = 8

/** 一帧弹簧跟底的产出：这一帧走多少像素、以及留给下一帧的速度（px/s，向上为正）。 */
internal data class BottomFollowSpringFrame(
    val stepPx: Float,
    val velocityPxPerSecond: Float,
)

/**
 * 跟底弹簧：临界阻尼二阶系统，和思考链折叠展开动画（StiffnessMediumLow + NoBouncy）同一条曲线。
 *
 * 方程（e 为剩余距离、v 为向上滚动速度）：
 * ```
 * v' = ω² · e − 2ζω · v
 * e' = −v
 * ```
 * 解析解是 `e(t) = e₀(1 + ωt)e^{−ωt}`：起点速度 0（开头慢慢起）、中段加速、
 * 末段自己减速到 0 并贴住落点 —— 全程一条曲线，没有任何切档点。
 *
 * 为什么替掉原来的三段式（0.3 温吞 + 0.12 收尾 + 三次末段缓出）：
 * 那三档每一档都要靠「剩余距离 / 时间」硬切，末段时长的上下限一截断又会冒出速度台阶，
 * 观感正是「开头拖、快到顶突然快」。弹簧是解析连续的，切档问题根本不存在。
 *
 * 稳态滞后 = 2v/ω（ζ = 1）：出字 500px/s 时落后 50px，比 0.3 那档的 150px 紧得多，
 * 又明显比 0.085 那档「一格一格顿上去」顺。
 *
 * 积分用半隐式欧拉并按子步长切分：ω·dt 保持在 0.2 以内，掉帧到 20fps 也不会发散。
 *
 * @param distancePx 这一帧量到的剩余距离（布局给的绝对误差，不是累加值）
 * @param velocityPxPerSecond 上一帧的弹簧速度；静止时传 0
 * @param elapsedSeconds 距上一帧的秒数
 * @param maxSpeedPxPerSecond 速度上限（px/s）：远距离追赶时不许一步冲上去
 * @param maxFrameSeconds 单帧时长上限：卡顿或从后台回来时别一次补一大截
 * @param snapDistancePx 剩余小于它就直接一帧对齐，不再走弹簧
 * @param minStepPx 位移下限：列表滚动按整像素取整，低于这个值的位移会被吞掉、累计不起来
 */
internal fun advanceBottomFollowSpring(
    distancePx: Float,
    velocityPxPerSecond: Float,
    elapsedSeconds: Float,
    maxSpeedPxPerSecond: Float,
    maxFrameSeconds: Float,
    snapDistancePx: Float,
    minStepPx: Float,
    omega: Float = BottomFollowSpringOmega,
    dampingRatio: Float = BottomFollowSpringDampingRatio,
): BottomFollowSpringFrame {
    if (distancePx <= 0f || elapsedSeconds <= 0f) {
        return BottomFollowSpringFrame(stepPx = 0f, velocityPxPerSecond = 0f)
    }
    if (distancePx <= snapDistancePx) {
        // 只剩不到 1px：一帧对齐，免得弹簧把最后一点拖成「一直在挪」。
        return BottomFollowSpringFrame(distancePx, velocityPxPerSecond)
    }

    val frameSeconds = elapsedSeconds.coerceAtMost(maxFrameSeconds)
    val substeps = ((frameSeconds / BottomFollowSpringMaxSubstepSeconds).toInt() + 1)
        .coerceIn(1, BottomFollowSpringMaxSubsteps)
    val dt = frameSeconds / substeps
    val omegaSquared = omega * omega
    val damping = 2f * dampingRatio * omega

    var remainingPx = distancePx
    var velocity = velocityPxPerSecond.coerceIn(0f, maxSpeedPxPerSecond)
    repeat(substeps) {
        if (remainingPx > 0f) {
            val acceleration = omegaSquared * remainingPx - damping * velocity
            velocity = (velocity + acceleration * dt).coerceIn(0f, maxSpeedPxPerSecond)
            remainingPx -= (velocity * dt).coerceAtMost(remainingPx)
        }
    }
    val walkedPx = distancePx - remainingPx
    if (walkedPx <= 0f) {
        return BottomFollowSpringFrame(stepPx = 0f, velocityPxPerSecond = velocity)
    }
    return BottomFollowSpringFrame(
        stepPx = walkedPx.coerceAtLeast(minStepPx).coerceAtMost(distancePx),
        velocityPxPerSecond = velocity,
    )
}


// ---------------------------------------------------------------------------
// 流式跟底：弹簧 + 出字速度前馈
//
// 纯弹簧的速度只由「剩余距离」决定，出字却是成坨的（一帧来好几个字、随后几帧不动），
// 于是速度跟着字一冲一顿 —— 屏幕上就是「等字、再追、再等」。
// 这里保留弹簧（曲线、加减速都是它给的），只把「等字」那一项补上：
// 把成坨的出字抹成一条平滑的平均速度当前馈，弹簧只负责「落后偏离目标」的修正。
// 没字的帧靠前馈继续走不会停，来字的帧落后误差略大、弹簧温和加速，不再一顿一顿。
// ---------------------------------------------------------------------------

/** 出字速度的平滑时间常数（秒）：越长，成坨出字的颗粒感被吸收得越干净。 */
internal const val StreamFollowContentSmoothingSeconds = 0.6f

/**
 * 稳态时画面落后「多少秒的内容」。
 *
 * 这里刻意用时间而不是像素：不同模型出字速度差三四倍（50 token/s 和 200 token/s），
 * 用固定像素的话，快模型落后 120px 只等于 77ms 的内容（看着贴死），
 * 慢模型同样的 120px 却等于 300ms（看着明显拖后）。改成按速度换算，
 * 不管多快多慢，屏幕上「慢半拍」的量感都是一致的。
 */
internal const val StreamFollowLagSeconds = 0.22f

/** 落后距离下限（px）：出字极慢时别贴死，留一点可感知的滞后。 */
internal const val StreamFollowMinLagPx = 60f

/** 落后距离上限（px）：出字极快时别让落后拉到一整屏。 */
internal const val StreamFollowMaxLagPx = 320f

/** 一帧匀速跟随的产出。 */
internal data class StreamFollowFrame(
    val stepPx: Float,
    val scrollSpeedPxPerSecond: Float,
    val smoothedContentSpeedPxPerSecond: Float,
)

/**
 * 流式跟底的一帧：弹簧负责「落后误差」，前馈负责「出字的平均速度」。
 *
 * 为什么不是纯弹簧：纯弹簧的速度只由剩余距离决定，出字一坨一坨来时，
 * 没字的帧距离不变、速度掉下来（像在等字），来字的帧距离猛增、速度冲上去，
 * 屏幕上就是「等、追、等、追」。
 * 这里把平滑后的出字速度当前馈，弹簧只处理「落后偏离目标」那一项：
 * 没字时靠前馈继续走，不会停；来字时只是落后误差略微变大，弹簧温和加速。
 * 二阶系统本身带加速/减速，所以不像纯匀速跟随那样一条直线。
 *
 * @param remainingPx 当前落后多少像素（正文底离视口底的距离）
 * @param contentSpeedPxPerSecond 本帧实测的出字速度（内容长高速度，px/s）
 * @param scrollSpeedPxPerSecond 上一帧的滚动速度；本轮刚开始时传 0
 * @param smoothedContentSpeedPxPerSecond 上一帧平滑后的出字速度；本轮刚开始时传 0
 * @param lagSeconds 稳态落后「多少秒的内容」
 * @param omega 弹簧角频率：越大越紧、曲线越短
 */
internal fun advanceSpringFollow(
    remainingPx: Float,
    contentSpeedPxPerSecond: Float,
    scrollSpeedPxPerSecond: Float,
    smoothedContentSpeedPxPerSecond: Float,
    elapsedSeconds: Float,
    maxSpeedPxPerSecond: Float,
    maxFrameSeconds: Float,
    snapDistancePx: Float,
    minStepPx: Float,
    lagSeconds: Float = StreamFollowLagSeconds,
    minLagPx: Float = StreamFollowMinLagPx,
    maxLagPx: Float = StreamFollowMaxLagPx,
    contentSmoothingSeconds: Float = StreamFollowContentSmoothingSeconds,
    omega: Float = BottomFollowSpringOmega,
    dampingRatio: Float = BottomFollowSpringDampingRatio,
): StreamFollowFrame {
    if (elapsedSeconds <= 0f) {
        return StreamFollowFrame(0f, scrollSpeedPxPerSecond, smoothedContentSpeedPxPerSecond)
    }
    if (remainingPx <= 0f) {
        return StreamFollowFrame(0f, 0f, smoothedContentSpeedPxPerSecond)
    }
    if (remainingPx <= snapDistancePx) {
        return StreamFollowFrame(remainingPx, scrollSpeedPxPerSecond, smoothedContentSpeedPxPerSecond)
    }
    val frameSeconds = elapsedSeconds.coerceAtMost(maxFrameSeconds)
    val substeps = ((frameSeconds / BottomFollowSpringMaxSubstepSeconds).toInt() + 1)
        .coerceIn(1, BottomFollowSpringMaxSubsteps)
    val dt = frameSeconds / substeps
    val contentAlpha = 1f - exp(-dt / contentSmoothingSeconds)
    val omegaSquared = omega * omega
    val damping = 2f * dampingRatio * omega

    var smoothed = smoothedContentSpeedPxPerSecond
    var speed = scrollSpeedPxPerSecond.coerceIn(0f, maxSpeedPxPerSecond)
    var remaining = remainingPx
    repeat(substeps) {
        // 前馈：把成坨出字抹成一条连续的平均速度。
        smoothed += (contentSpeedPxPerSecond.coerceAtLeast(0f) - smoothed) * contentAlpha
        val targetLagPx = (smoothed * lagSeconds).coerceIn(minLagPx, maxLagPx)
        // 弹簧只处理「落后偏离目标」这一项，相对速度用 speed - smoothed。
        val lagError = remaining - targetLagPx
        val relativeSpeed = speed - smoothed
        val acceleration = omegaSquared * lagError - damping * relativeSpeed
        speed = (speed + acceleration * dt).coerceIn(0f, maxSpeedPxPerSecond)
        remaining -= (speed * dt).coerceAtMost(remaining)
    }
    val walkedPx = remainingPx - remaining
    if (walkedPx <= 0f) {
        return StreamFollowFrame(0f, speed, smoothed)
    }
    return StreamFollowFrame(
        stepPx = walkedPx.coerceAtLeast(minStepPx).coerceAtMost(remainingPx),
        scrollSpeedPxPerSecond = speed,
        smoothedContentSpeedPxPerSecond = smoothed,
    )
}


// 逐帧判定键盘是否正在抬起时，inset 至少要比上一帧多这么多像素才算数，
// 用来吃掉测量抖动与整像素取整。
internal const val ImeRisingEpsilonPx = 0.5f

/**
 * 这一帧键盘是否正在把视口顶上去。
 *
 * 只看「当前值比上一帧大」，不引入任何时间窗口：键盘抬起动画期间每帧都在长，
 * 整段动画都判成真；动画一停立刻判成假，跟底马上换回自己的曲线。
 *
 * 为什么不能用 keyboardLiftSettling：IME 抬升那条 effect 在流式期间会直接 return，
 * 从不置位，于是流式里弹键盘只能靠这个几何信号认出来。
 *
 * @param bottomInsetPx 当前底部内容内边距（含 IME）
 * @param previousBottomInsetPx 上一帧的底部内容内边距
 * @param imeBottomPx 当前 IME 高度
 * @param previousImeBottomPx 上一帧的 IME 高度
 */
/**
 * 本轮流式回答刚起步时，跟底先按住多久（秒）。
 *
 * 目的是让「开头慢」真的看得见：回答一开始就把跟底挂到稳态，屏幕上只是一个固定滞后在匀速滑；
 * 先按住半秒，正文自己往下长一段，之后弹簧再从静止去追这一整段，起步才有明显的加速过程。
 */
internal const val StreamFollowStartDelaySeconds = 0.5f

/**
 * 本轮流式是否还处在「起步按住期」。
 *
 * @param streamStartAtMs 本轮流式开始的时刻（elapsedRealtime 毫秒）；0 表示当前不在流式
 * @param nowMs 当前时刻（elapsedRealtime 毫秒）
 */
internal fun isHoldingStreamFollowStart(
    streamStartAtMs: Long,
    nowMs: Long,
    delaySeconds: Float = StreamFollowStartDelaySeconds,
): Boolean {
    if (streamStartAtMs <= 0L) return false
    val elapsedMs = nowMs - streamStartAtMs
    if (elapsedMs < 0L) return false
    return elapsedMs < (delaySeconds * 1000f).toLong()
}

internal fun isImeRisingNow(
    bottomInsetPx: Float,
    previousBottomInsetPx: Float,
    imeBottomPx: Float,
    previousImeBottomPx: Float,
): Boolean =
    bottomInsetPx > previousBottomInsetPx + ImeRisingEpsilonPx ||
        imeBottomPx > previousImeBottomPx + ImeRisingEpsilonPx

/**
 * 非流式自动停靠的门槛：时间线尾条必须还是「会话打开时那条 / 本轮刚答完那条」。
 *
 * 同一次组合里有两个写手会去摆历史落点：
 * 1. 首帧的 `requestScrollToItem(index, scrollOffset = historyDockOffsetPx)`：结构偏移 +
 *    常量估算，由下一次布局直接采用，没有可见动画；
 * 2. `snapAnswerToTop`：逐帧探测首行再 scrollBy，是可见位移。
 *
 * 两者落点算法本来就不一致（一个按条目顶 + 常量，一个按首行实测）。打开会话时
 * `initialDockKey == answerId` 把两条路都判成「不用动」，所以问题只在会话打开之后
 * 尾条换人时才现形：删掉一条回答 / 编辑改出新尾条，1 与 2 会一前一后各摆一次，
 * 屏幕上就是「先落到一处、再挪一下」的抖动。
 *
 * 门槛只拦第 2 条（逐帧那个），第 1 条照常落一次位——于是删除后的停靠仍然发生，
 * 但整条链路只有一次落点：一跳结束，不再抖。
 *
 * 尾条没换人时一律放行；`openedTailKey` 还没取到（会话刚打开、消息还在加载）也放行，
 * 避免把正常的第一屏落点误拦。
 *
 * @param tailKey 当前时间线尾条的 key（没有尾条时传 null）
 * @param openedTailKey 会话打开时的尾条 key；本轮流式答完会刷新成本轮那条
 */
internal fun shouldSnapDockForTail(tailKey: String?, openedTailKey: String?): Boolean {
    if (tailKey == null) return false
    if (openedTailKey == null) return true
    return tailKey == openedTailKey
}

/**
 * 这条回答是不是「还该继续停靠的那一条」——允许它后面跟着上下文压缩 / 停止提示这类 notice。
 *
 * 原来的判据是「时间线尾条就是它」。这个判据在正常情况下没问题，但压缩提示常常紧跟回答之后
 * （答完那一刻刚好触发压缩），它一出现尾条就换了人，于是：
 * - `streamingAnswerId`（尾条回答）变成 null，`handoffStreamingAnswerId` 跟着 null，
 *   跟底协程的 `waitingForDockHandoff()` 直接判假 —— 跟底永不停笔，一路跟到底；
 * - 停靠那个 LaunchedEffect 的 key 一变就重跑，第一句就是「尾条不是它」当场退出。
 * 表现就是「答完刚好触发压缩 → 完全不停靠，一直跟着流到底」。
 *
 * 所以这里把「末尾连续的 SystemNotice」当作不存在：它们只是事件提示，不构成新的正文，
 * 不该改变停靠目标。真正的换人（后面又冒出新的回答、工具链、用户消息）才判假。
 *
 * @param entries 当前时间线
 * @param answerId 待停靠的回答 id；null 直接判假
 */
internal fun isDockTailAnswer(entries: List<AgentTimelineEntry>, answerId: String?): Boolean {
    if (answerId == null) return false
    for (index in entries.indices.reversed()) {
        val entry = entries[index]
        if (entry.key == answerId) return true
        // 工具链 / 思考过程成组出现，它后面还有东西要出：交给默认跟底。
        if (entry !is AgentTimelineEntry.Message) return false
        // 只有 notice 可以「忽略着往后看」；其它消息（新回答、用户消息）都算换人。
        if (entry.message !is SystemNoticeMessageUi) return false
    }
    return false
}

// 首行字顶相对条目顶边的合理上限（px）：超过说明这一帧的测量还是上一屏的旧值，不能用。
// 「等正文继续长高」的帧预算：约 0.4 秒。首行在跟底冻结后不会再动，长等无意义。
internal const val WaitForGrowthFrameBudget = 24

// 流式期间的同一份预算：正文一定还在长，这里只防死循环（约 5 秒）。
internal const val StreamingGrowthFrameBudget = 300

// awaitAnswerReachTop 的死等上限（约 15 秒）：落点物理不可达时及时交回外层重试。
internal const val AwaitReachTopFrameBudget = 900

// 收尾落点判定前的稳定帧数：等 LazyColumn 按新正文重新测量完再读滚动几何。
internal const val TailSettleFrameBudget = 3

// 「首行越过顶栏下沿」的判定容差（px）：吃掉整像素舍入，别把刚贴顶误判成越过。
internal const val DockExceedTolerancePx = 2f

// 停靠重试的退避：前几次快速重来，之后指数放大到上限，避免空转烧帧。
internal const val DockRetryBackoffStart = 4

internal const val DockRetryMaxBackoffFrames = 60

// 「用户接管」状态的存活时间：手指离开并静置这么久之后就恢复自动停靠。
// 取 8 秒：连续阅读时会不断拖动、每次拖动都刷新计时，等于一直保护；读完停手后自然恢复。
// 以前这个状态只在 isStreaming false→true 时清除，同一次 run 的多段回答期间根本不清，
// 于是一次拖动 / 一次打字就把后续每一轮都变成「一路跟到底」。
internal const val DockUserInterruptTtlMs = 8_000L

// 停靠看门狗：间隔、偏离容差与纠正次数上限。
internal const val DockWatchdogIntervalMs = 500L

internal val DockWatchdogTolerance = 8.dp

internal const val DockWatchdogLimit = 3

/** 停靠看门狗开关：自动跟顶到流式结束为止，结束后不再自动纠正视口。 */
internal const val DockWatchdogEnabled = false

// 抖动熔断：无人操作时视口方向翻转这么多次，就认定是自动滚动在拉锯。
internal const val ScrollJitterFlipLimit = 5

// 两次翻转之间隔了这么多帧就把计数清零，正常的一次性跳转/缓慢浏览不会被误判。
internal const val ScrollJitterFlipWindowFrames = 30

internal const val ScrollJitterTag = "EtaChatScroll"

// 停靠闭环的进展守卫：连续这么多帧残差没变小就收手（约 0.35 秒）。
internal const val DockStallFrameLimit = 20

internal const val EXPAND_REANCHOR_SUPPRESS_MS = 350L

internal const val BOTTOM_SETTLE_TIMEOUT_MS = 600L

internal class TimelineEntriesCache {
    var entries: List<AgentTimelineEntry> = emptyList()
}

/** 空白首页问候语的放大倍数（约两档字号）。 */
internal const val EmptyGreetingFontScale = 1.3f

/** TextUnit 未指定时不能参与算术，原样返回，避免行高未设置时报错。 */
internal fun TextUnit.scaleIfSpecified(factor: Float): TextUnit =
    if (this == TextUnit.Unspecified) this else this * factor

/** 滚动条宽度、与屏幕边缘的距离与上下留白。 */
private val ScrollIndicatorWidth = 3.dp

internal val ScrollIndicatorEndInset = 2.dp

internal val ScrollIndicatorVerticalInset = 10.dp

private val ScrollIndicatorMinThumb = 36.dp

/** 完全静止后等待多久开始渐隐，避免惯性滚动尾巴让滚动条闪一下。 */
private const val ScrollIndicatorIdleDelayMs = 550L

/**
 * 滚动条跟随采样值的平滑时长。
 *
 * LazyColumn 不暴露总内容高度，采样只能由「已测量过消息项的高度」累计推算；新消息项进入视口时
 * 推算值会小幅跳变，直接绘制就是用户看到的「长度突然一变」。这里用很短的线性补间把跳变磨平，
 * 又不足以让位置明显滞后于手指。
 */
private const val ScrollIndicatorFollowMs = 120

/** 采样结果：滚动进度与滑块长度占比；null 表示内容不足一屏。 */
private data class ScrollIndicatorMetrics(
    val progress: Float,
    val thumbFraction: Float,
)

/**
 * 滚动条采样器：按消息项索引缓存已测量的高度。
 *
 * 只用「当前可见项平均高度 × 总项数」估算总高度时，可见项集合每变一次平均高度就跳一次，
 * 滑块长度随之忽长忽短。缓存后总高度 = 已测量项之和 + 未测量项 × 平均值，随滚动单调收敛，
 * 位置也按像素而不是按项数推进，滚动速度才均匀。
 */
private class ScrollIndicatorSampler {
    /** 已测量高度，按条目 key 而不是 index 缓存。 */
    private val heights = HashMap<Any, Int>()

    /** 在底部实测到的滚动总距离（px）；0 表示还没到底过。 */
    private var calibratedRangePx = 0f
    private var lastTotalItems = 0

    fun sample(state: LazyListState, keys: List<Any>): ScrollIndicatorMetrics? {
        val info = state.layoutInfo
        val totalItems = info.totalItemsCount
        val visible = info.visibleItemsInfo
        if (totalItems <= 0 || visible.isEmpty()) return null

        // 会话切换或整体替换（项数骤减）：缓存与校准都失效，重新估算。
        val shrank = lastTotalItems > 0 && totalItems < lastTotalItems - 20 &&
            totalItems < lastTotalItems * 3 / 5
        if (shrank) {
            heights.clear()
            calibratedRangePx = 0f
        }

        if (heights.size > 6000) heights.clear()
        visible.forEach { item ->
            keys.getOrNull(item.index)?.let { key -> heights[key] = item.size }
        }

        val measuredSum = heights.values.sum().toFloat()
        val average = (measuredSum / heights.size).coerceAtLeast(1f)
        val viewportPx = (info.viewportEndOffset - info.viewportStartOffset)
            .coerceAtLeast(1)
            .toFloat()

        // 分页加载更早消息后项数增加：把新增部分按平均高度并入已校准的总距离。
        // 之前是直接丢弃校准回到推算值，分母一换滑块就会瞬移。
        if (!shrank && calibratedRangePx > 0f && lastTotalItems > 0 && totalItems > lastTotalItems) {
            calibratedRangePx += (totalItems - lastTotalItems) * average
        }
        lastTotalItems = totalItems

        val first = visible.first()
        // 视口顶部内边距（顶栏高度）不算滚动距离，减掉后滑到顶时进度才是 0。
        val firstTopInViewport = (first.offset - info.viewportStartOffset).toFloat()
        val insideFirst = (-firstTopInViewport).coerceIn(0f, first.size.toFloat())
        var beforeFirst = 0f
        for (index in 0 until first.index) {
            beforeFirst += keys.getOrNull(index)?.let { key -> heights[key] }?.toFloat() ?: average
        }
        val scrolledPx = beforeFirst + insideFirst

        // canScrollForward == false 表示已经真的到底：此时「已滚动距离 + 视口高度」就是真实内容高度。
        // 用探底实测值校准，避免高度推算偏高时进度永远停在中间、滑到底也到不了 100%。
        val atBottom = !state.canScrollForward && scrolledPx > 0f
        if (atBottom) calibratedRangePx = scrolledPx
        val contentPx = if (calibratedRangePx > 0f) {
            calibratedRangePx + viewportPx
        } else {
            measuredSum + (totalItems - heights.size).coerceAtLeast(0) * average
        }
        if (contentPx <= viewportPx * 1.02f) return null
        val maxScrollPx = (contentPx - viewportPx).coerceAtLeast(1f)
        return ScrollIndicatorMetrics(
            progress = if (atBottom) 1f else (scrolledPx / maxScrollPx).coerceIn(0f, 1f),
            thumbFraction = (viewportPx / contentPx).coerceIn(0.06f, 1f),
        )
    }
}

/**
 * 会话滚动条。
 *
 * - 只在滚动（拖动或惯性）时显示，停止后渐隐；
 * - 两端圆角，不是直角；
 * - 采样与绘制分离：采样在 snapshotFlow 里做补间，绘制在 Canvas 的 draw 阶段读动画值，
 *   不触发重组，滚动过程中每帧连续更新。
 */
@Composable
internal fun ChatScrollIndicator(
    scrollState: LazyListState,
    itemKeys: List<Any>,
    modifier: Modifier = Modifier,
) {
    val sampler = remember(scrollState) { ScrollIndicatorSampler() }
    val progress = remember { Animatable(0f) }
    val length = remember { Animatable(0f) }
    val visibility = remember { Animatable(0f) }
    val thumbColor = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.32f)

    // 采样流共享给两条补间：位置跟手（直接落位），长度做短补间磨平跳变。
    val samples = remember(scrollState, itemKeys) {
        snapshotFlow { sampler.sample(scrollState, itemKeys) }.distinctUntilChanged()
    }
    LaunchedEffect(samples) {
        samples.collectLatest { sample ->
            val target = sample?.progress ?: return@collectLatest
            progress.snapTo(target)
        }
    }
    LaunchedEffect(samples) {
        samples.collectLatest { sample ->
            val target = sample?.thumbFraction ?: return@collectLatest
            // 差值很大说明是一次跳转（如打开长会话直接到底），直接落位，不做扫动。
            if (abs(target - length.value) > 0.4f) {
                length.snapTo(target)
            } else {
                length.animateTo(
                    targetValue = target,
                    animationSpec = tween(ScrollIndicatorFollowMs, easing = LinearEasing),
                )
            }
        }
    }

    val isScrolling by remember(scrollState) {
        derivedStateOf { scrollState.isScrollInProgress }
    }
    LaunchedEffect(isScrolling) {
        if (isScrolling) {
            visibility.animateTo(1f, tween(durationMillis = 110))
        } else {
            delay(ScrollIndicatorIdleDelayMs)
            visibility.animateTo(0f, tween(durationMillis = 420))
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxHeight()
            .width(ScrollIndicatorWidth),
    ) {
        val opacity = visibility.value
        val fraction = length.value
        if (opacity <= 0.01f || fraction <= 0f) return@Canvas
        val track = size.height
        if (track <= 0f) return@Canvas
        val minThumb = ScrollIndicatorMinThumb.toPx().coerceAtMost(track)
        val thumb = (track * fraction).coerceIn(minThumb, track)
        val top = ((track - thumb) * progress.value).coerceIn(0f, track - thumb)
        drawRoundRect(
            color = thumbColor.copy(alpha = thumbColor.alpha * opacity),
            topLeft = Offset(0f, top),
            size = Size(size.width, thumb),
            cornerRadius = CornerRadius(thumb / 2f),
        )
    }
}
