package io.github.mangi.eta.ui.components.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import io.github.mangi.eta.ui.components.KEYBOARD_LIFT_RESPONSE_SECONDS
import io.github.mangi.eta.ui.components.KEYBOARD_LIFT_MAX_SPEED_DP_PER_SECOND
import io.github.mangi.eta.ui.components.BottomFollowSpringOmega
import io.github.mangi.eta.ui.components.advanceBottomFollowSpring
import io.github.mangi.eta.ui.components.clampBottomFollowStep
import io.github.mangi.eta.ui.components.StreamFollowLagSeconds
import io.github.mangi.eta.ui.components.StreamFollowMaxLagPx
import io.github.mangi.eta.ui.components.StreamFollowMinLagPx
import io.github.mangi.eta.ui.components.advanceSpringFollow
import io.github.mangi.eta.ui.components.isDockTailAnswer
import io.github.mangi.eta.ui.components.isHoldingStreamFollowStart
import io.github.mangi.eta.ui.components.shouldSnapDockForTail
import io.github.mangi.eta.ui.components.isImeRisingNow
import io.github.mangi.eta.ui.components.dockLandingSpeedPxPerSecond
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi

class AgentChatScrollPolicyTest {
    @Test
    fun networkCompletionKeepsFollowingUntilRenderedTailSettles() {
        assertTrue(
            resolveBottomFollowEnabled(
                isStreaming = false,
                keepBottomAnchored = true,
                isUserDragging = false,
                isBottomSettling = true,
            )
        )
    }

    @Test
    fun keyboardLiftStepIsFasterThanStreamingFollow() {
        val streamingStep = smoothBottomFollowStep(
            distancePx = 300f,
            elapsedSeconds = 1f / 60f,
            density = 3f,
        )
        val liftStep = smoothBottomFollowStep(
            distancePx = 300f,
            elapsedSeconds = 1f / 60f,
            density = 3f,
            responseSeconds = KEYBOARD_LIFT_RESPONSE_SECONDS,
            maxSpeedDpPerSecond = KEYBOARD_LIFT_MAX_SPEED_DP_PER_SECOND,
        )
        assertTrue(liftStep > streamingStep * 1.5f)
        assertTrue(liftStep <= 300f)
    }

    @Test
    fun keyboardLiftFollowsBottomWhileReaderStaysAtBottom() {
        assertTrue(
            resolveBottomFollowEnabled(
                isStreaming = false,
                keepBottomAnchored = true,
                isUserDragging = false,
                keyboardLiftSettling = true,
            )
        )
    }

    @Test
    fun keyboardLiftDoesNotPullReaderBackFromHistory() {
        assertFalse(
            resolveBottomFollowEnabled(
                isStreaming = false,
                keepBottomAnchored = false,
                isUserDragging = false,
                keyboardLiftSettling = true,
            )
        )
    }

    @Test
    fun keyboardLiftStopsWhileDragging() {
        assertFalse(
            resolveBottomFollowEnabled(
                isStreaming = false,
                keepBottomAnchored = true,
                isUserDragging = true,
                keyboardLiftSettling = true,
            )
        )
    }

    @Test
    fun draggingInterruptsCompletionFollowing() {
        assertFalse(
            resolveBottomFollowEnabled(
                isStreaming = false,
                keepBottomAnchored = true,
                isUserDragging = true,
                isBottomSettling = true,
            )
        )
    }

    @Test
    fun completionDoesNotPullReaderBackFromHistory() {
        assertFalse(
            resolveBottomFollowEnabled(
                isStreaming = false,
                keepBottomAnchored = false,
                isUserDragging = false,
                isBottomSettling = true,
            )
        )
    }

    @Test
    fun completedContentExpansionDoesNotFollowBottom() {
        assertFalse(
            resolveBottomFollowEnabled(
                isStreaming = false,
                keepBottomAnchored = true,
                isUserDragging = false,
            )
        )
    }

    @Test
    fun streamingTailGrowthFollowsBottom() {
        assertTrue(
            resolveBottomFollowEnabled(
                isStreaming = true,
                keepBottomAnchored = true,
                isUserDragging = false,
            )
        )
    }

    @Test
    fun completedConversationDoesNotJumpToInitialBottom() {
        assertFalse(
            shouldRequestInitialBottom(
                isStreaming = false,
                keepBottomAnchored = true,
                isUserDragging = false,
            )
        )
    }

    @Test
    fun streamingConversationRequestsInitialBottom() {
        assertTrue(
            shouldRequestInitialBottom(
                isStreaming = true,
                keepBottomAnchored = true,
                isUserDragging = false,
            )
        )
    }

    @Test
    fun contentGrowthDoesNotDisableBottomFollowing() {
        assertTrue(
            resolveKeepBottomAnchored(
                current = true,
                isUserDragging = false,
                isAtBottom = false,
            )
        )
    }

    @Test
    fun draggingAwayFromBottomDisablesFollowing() {
        assertFalse(
            resolveKeepBottomAnchored(
                current = true,
                isUserDragging = true,
                isAtBottom = false,
            )
        )
    }

    @Test
    fun reachingBottomEnablesFollowingAgain() {
        assertTrue(
            resolveKeepBottomAnchored(
                current = false,
                isUserDragging = false,
                isAtBottom = true,
            )
        )
    }

    @Test
    fun expandingContentSuppressesImmediateBottomReanchorUntilAnimationSettles() {
        assertFalse(
            resolveKeepBottomAnchored(
                current = false,
                isUserDragging = false,
                isAtBottom = true,
                suppressAutoReanchor = true,
            )
        )
        assertTrue(
            resolveKeepBottomAnchored(
                current = false,
                isUserDragging = true,
                isAtBottom = true,
                suppressAutoReanchor = true,
            )
        )
    }

    @Test
    fun growingTailOnlyScrollsByTheOverflowDistance() {
        assertEquals(
            BottomFollowDecision(scrollByPx = 24),
            resolveBottomFollowDecision(
                enabled = true,
                bottomItemIndex = 8,
                sentinelBottom = 1024,
                viewportEnd = 1000,
                lastVisibleIndex = 8,
            ),
        )
    }

    @Test
    fun largeAppendRequestsBottomOnlyWhenSentinelLeftTheViewport() {
        assertEquals(
            BottomFollowDecision(requestIndex = 8),
            resolveBottomFollowDecision(
                enabled = true,
                bottomItemIndex = 8,
                sentinelBottom = null,
                viewportEnd = 1000,
                lastVisibleIndex = 6,
            ),
        )
    }

    @Test
    fun streamingAnswerCatchUpUsesSmoothDistanceInsteadOfJumpingToBottom() {
        assertEquals(
            BottomFollowDecision(scrollByPx = 1000),
            resolveBottomFollowDecision(
                enabled = true,
                bottomItemIndex = 8,
                sentinelBottom = null,
                viewportEnd = 1000,
                lastVisibleIndex = 6,
                allowMissingSentinelJump = false,
            ),
        )
    }

    @Test
    fun disabledFollowingNeverMovesTheList() {
        assertEquals(
            BottomFollowDecision(),
            resolveBottomFollowDecision(
                enabled = false,
                bottomItemIndex = 8,
                sentinelBottom = 1100,
                viewportEnd = 1000,
                lastVisibleIndex = 8,
            ),
        )
    }

    // 防过冲限位：跟底每一步都不能把正文首行推过停靠落点。
    @Test
    fun followStepIsClampedToDockHeadroom() {
        assertEquals(5f, clampBottomFollowStep(stepPx = 12f, dockHeadroomPx = 5f), 0.001f)
        assertEquals(0f, clampBottomFollowStep(stepPx = 12f, dockHeadroomPx = 0f), 0.001f)
        // 首行已经越过落点（实测残差为负）：这一帧绝不再往前滚，也不许反向拉。
        assertEquals(0f, clampBottomFollowStep(stepPx = 12f, dockHeadroomPx = -9f), 0.001f)
    }

    @Test
    fun followStepKeepsFullDistanceWithoutDockConstraint() {
        assertEquals(12f, clampBottomFollowStep(stepPx = 12f, dockHeadroomPx = null), 0.001f)
        assertEquals(12f, clampBottomFollowStep(stepPx = 12f, dockHeadroomPx = 40f), 0.001f)
        assertEquals(0f, clampBottomFollowStep(stepPx = 0f, dockHeadroomPx = null), 0.001f)
    }

    // 弹簧起步：从静止开始，位移逐帧递增（开头慢慢起，不是一上来就全速）。
    @Test
    fun springStartsFromRestAndSettlesWithoutOvershoot() {
        val distancePx = 300f
        val frameSeconds = 1f / 60f
        var remainingPx = distancePx
        var velocity = 0f
        var walkedPx = 0f
        val steps = mutableListOf<Float>()
        repeat(60) {
            val frame = advanceBottomFollowSpring(
                distancePx = remainingPx,
                velocityPxPerSecond = velocity,
                elapsedSeconds = frameSeconds,
                maxSpeedPxPerSecond = 4000f,
                maxFrameSeconds = 0.05f,
                snapDistancePx = 0.75f,
                minStepPx = 0f,
            )
            velocity = frame.velocityPxPerSecond
            remainingPx = (remainingPx - frame.stepPx).coerceAtLeast(0f)
            walkedPx += frame.stepPx
            steps += frame.stepPx
        }
        // 起点确实是「慢」的：首帧位移远小于中段峰值。
        assertTrue("首帧不该一上来就全速，实际 " + steps[0], steps[0] < steps[2])
        // 单调加速（临界阻尼、无过冲）：速度峰值出现在 1/ω 附近，之后再单调减速。
        assertTrue(steps[0] < steps[1])
        assertTrue(steps[1] < steps[2])
        assertTrue("末帧应已几乎不动，实际 " + steps.last(), steps.last() <= steps[steps.size / 2])
        // 全程不过冲：走过的总量永远不超过剩余距离。
        assertTrue("出现回弹过冲，走过 " + walkedPx, walkedPx <= distancePx + 0.01f)
        // 1 秒内贴住落点（ω = 20 时解析解已衰减到 1e-5 量级）。
        assertTrue("未收敛，剩余 " + remainingPx, remainingPx < 1f)
    }

    // 稳态滞后 = 2v/ω：出字越快落后越多，但始终有限，不会越追越远。
    @Test
    fun springHoldsSteadyStateLagNearTwoVelocityOverOmega() {
        val pixelsPerSecond = 500f
        val frameSeconds = 1f / 60f
        var remainingPx = 0f
        var velocity = 0f
        repeat(120) {
            // 每帧正文长高一段，等价于「出字 500px/s」。
            remainingPx += pixelsPerSecond * frameSeconds
            val frame = advanceBottomFollowSpring(
                distancePx = remainingPx,
                velocityPxPerSecond = velocity,
                elapsedSeconds = frameSeconds,
                maxSpeedPxPerSecond = 20000f,
                maxFrameSeconds = 0.05f,
                snapDistancePx = 0f,
                minStepPx = 0f,
            )
            velocity = frame.velocityPxPerSecond
            remainingPx -= frame.stepPx
        }
        // 稳态速度追上出字速度（差几个百分点来自离散积分）。
        assertEquals(pixelsPerSecond, velocity, pixelsPerSecond * 0.1f)
        // 滞后稳定在 2v/ω = 50px 附近：不再像 0.3 那档一样落后 150px。
        assertEquals(2f * pixelsPerSecond / BottomFollowSpringOmega, remainingPx, 10f)
    }

    // 只剩不到 1px 时一帧对齐，不走弹簧（否则最后一点会「一直在挪」）。
    @Test
    fun springSnapsTinyRemainderInOneFrame() {
        val frame = advanceBottomFollowSpring(
            distancePx = 0.4f,
            velocityPxPerSecond = 0f,
            elapsedSeconds = 1f / 60f,
            maxSpeedPxPerSecond = 4000f,
            maxFrameSeconds = 0.05f,
            snapDistancePx = 0.75f,
            minStepPx = 0f,
        )
        assertEquals(0.4f, frame.stepPx, 0.0001f)
    }

    // 远距离追赶必须限速：不许一帧冲出去一大截。
    @Test
    fun springStepIsCappedByMaxSpeed() {
        val frameSeconds = 1f / 60f
        val frame = advanceBottomFollowSpring(
            distancePx = 5000f,
            velocityPxPerSecond = 0f,
            elapsedSeconds = frameSeconds,
            maxSpeedPxPerSecond = 100f,
            maxFrameSeconds = 0.05f,
            snapDistancePx = 0.75f,
            minStepPx = 0f,
        )
        assertTrue("超速：${frame.stepPx}", frame.stepPx <= 100f * frameSeconds + 0.001f)
    }

    // 单帧时长被夹住：掉帧或从后台回来时不能一次补一大截。
    @Test
    fun springClampsHugeFrameDelta() {
        val huge = advanceBottomFollowSpring(
            distancePx = 500f,
            velocityPxPerSecond = 0f,
            elapsedSeconds = 2f,
            maxSpeedPxPerSecond = 100000f,
            maxFrameSeconds = 0.05f,
            snapDistancePx = 0.75f,
            minStepPx = 0f,
        )
        val capped = advanceBottomFollowSpring(
            distancePx = 500f,
            velocityPxPerSecond = 0f,
            elapsedSeconds = 0.05f,
            maxSpeedPxPerSecond = 100000f,
            maxFrameSeconds = 0.05f,
            snapDistancePx = 0.75f,
            minStepPx = 0f,
        )
        assertEquals(capped.stepPx, huge.stepPx, 0.001f)
    }


    // 尾条换人（删掉一条回答 / 编辑出新尾条）：逐帧落点这条路必须让位，只留首帧那一次。
    @Test
    fun dockSnapIsSkippedWhenTailChangedSinceOpen() {
        assertTrue(shouldSnapDockForTail(tailKey = "m1", openedTailKey = "m1"))
        // 基准还没取到（消息仍在加载）：放行，别拦正常第一屏落点。
        assertTrue(shouldSnapDockForTail(tailKey = "m1", openedTailKey = null))
        assertFalse(shouldSnapDockForTail(tailKey = "m2", openedTailKey = "m1"))
        assertFalse(shouldSnapDockForTail(tailKey = null, openedTailKey = "m1"))
    }
    // 键盘抬起逐帧判定：只认「当前 inset / IME 比上一帧大」，不用任何时间窗口。
    @Test
    fun imeRiseIsDetectedPerFrameOnly() {
        // 纹丝不动：不是抬起。
        assertFalse(isImeRisingNow(120f, 120f, 800f, 800f))
        // 键盘动画中间：这一帧比上一帧高，就是「正在抬」，走默认快曲线。
        assertTrue(isImeRisingNow(360f, 300f, 800f, 740f))
        // 只有 IME 高度涨、内边距还没跟上，同样算抬起。
        assertTrue(isImeRisingNow(300f, 300f, 800f, 740f))
        // 亚像素抖动不该被当成抬起。
        assertFalse(isImeRisingNow(300.2f, 300f, 740.2f, 740f))
        // 键盘收起（变小）也不是抬起：收键盘不需要快曲线。
        assertFalse(isImeRisingNow(60f, 300f, 0f, 740f))
    }

    // 尾随的 notice（上下文压缩 / 停止提示）不该让停靠失效。
    // 压缩提示常常紧跟回答之后：按「尾条就是它」判，尾条一换人整条停靠链路就断了，
    // 表现是「答完刚好触发压缩 → 一路跟到底、完全不停靠」。
    @Test
    fun dockTailIgnoresTrailingNotices() {
        fun answer(id: String) = AgentTimelineEntry.Message(
            AgentMessageUi(id = id, content = "正文"),
        )
        fun notice(id: String) = AgentTimelineEntry.Message(
            SystemNoticeMessageUi(id = id, code = SystemNoticeCode.ContextCompaction),
        )
        // 尾条就是回答：正常停靠。
        assertTrue(isDockTailAnswer(listOf(answer("a1")), "a1"))
        // 回答后面跟着压缩提示：仍然算停靠目标。
        assertTrue(isDockTailAnswer(listOf(answer("a1"), notice("n1")), "a1"))
        // 连续多条 notice（压缩中 → 压缩完成）同样忽略。
        assertTrue(isDockTailAnswer(listOf(answer("a1"), notice("n1"), notice("n2")), "a1"))
        // 后面又冒出新回答：真换人，交给默认跟底。
        assertFalse(isDockTailAnswer(listOf(answer("a1"), answer("a2")), "a1"))
        // 回答在中间、后面还有工具链分组：同样不算。
        assertFalse(
            isDockTailAnswer(
                listOf(answer("a1"), AgentTimelineEntry.WorkProcess(key = "w1", messages = emptyList())),
                "a1",
            )
        )
        // 回答根本不在时间线里。
        assertFalse(isDockTailAnswer(listOf(notice("n1")), "a1"))
        assertFalse(isDockTailAnswer(emptyList(), "a1"))
        // answerId 为 null 直接判假。
        assertFalse(isDockTailAnswer(listOf(answer("a1")), null))
    }

    // 流式刚起步的半秒内按住跟底：正文先自己往下长，之后弹簧再从静止去追这一段。
    @Test
    fun streamStartHoldsFollowForHalfSecond() {
        val startedAt = 1_000_000L
        // 不在流式（起点 0）、或时钟还没走到起点：都按「不按住」处理，不能把跟底卡死。
        assertFalse(isHoldingStreamFollowStart(streamStartAtMs = 0L, nowMs = startedAt))
        assertFalse(isHoldingStreamFollowStart(streamStartAtMs = startedAt, nowMs = startedAt - 50L))
        // 刚起步 200ms：还按着不动。
        assertTrue(isHoldingStreamFollowStart(streamStartAtMs = startedAt, nowMs = startedAt + 200L))
        // 差一点到半秒：仍然按着。
        assertTrue(isHoldingStreamFollowStart(streamStartAtMs = startedAt, nowMs = startedAt + 499L))
        // 到点放开：交给弹簧从静止起步。
        assertFalse(isHoldingStreamFollowStart(streamStartAtMs = startedAt, nowMs = startedAt + 500L))
        assertFalse(isHoldingStreamFollowStart(streamStartAtMs = startedAt, nowMs = startedAt + 900L))
    }

    // 流式匀速跟随：字成坨地来（每 6 帧来一坨，中间 5 帧没字），滚动速度仍然平滑连续，
    // 不会「没字就停、来字就冲」——这正是要治的顿感。
    @Test
    fun streamFollowStaysSmoothWhenTextArrivesInChunks() {
        val frameSeconds = 1f / 60f
        var remainingPx = 0f
        var speed = 0f
        var smoothed = 0f
        var previousRemainingPx = 0f
        var previousStepPx = 0f
        val speeds = mutableListOf<Float>()
        var minRemaining = Float.MAX_VALUE
        var maxRemaining = 0f
        repeat(180) { index ->
            // 每 6 帧来 60px 一坨（合 600px/s 的平均出字速度），其余帧完全没字。
            if (index % 6 == 0) remainingPx += 60f
            val contentSpeed = (
                (remainingPx - previousRemainingPx + previousStepPx) / frameSeconds
                ).coerceAtLeast(0f)
            previousRemainingPx = remainingPx
            val frame = advanceSpringFollow(
                remainingPx = remainingPx,
                contentSpeedPxPerSecond = contentSpeed,
                scrollSpeedPxPerSecond = speed,
                smoothedContentSpeedPxPerSecond = smoothed,
                elapsedSeconds = frameSeconds,
                maxSpeedPxPerSecond = 8000f,
                maxFrameSeconds = 0.05f,
                snapDistancePx = 0.75f,
                minStepPx = 0f,
            )
            speed = frame.scrollSpeedPxPerSecond
            smoothed = frame.smoothedContentSpeedPxPerSecond
            remainingPx -= frame.stepPx
            previousStepPx = frame.stepPx
            if (index >= 60) {
                speeds += speed
                minRemaining = minOf(minRemaining, remainingPx)
                maxRemaining = maxOf(maxRemaining, remainingPx)
            }
        }
        // 速度稳定在平均值 600 附近：成坨出字被平滑掉，波动不超过两成。
        val maxSpeed = speeds.max()
        val minSpeed = speeds.min()
        assertTrue("滚动速度波动过大：" + minSpeed + " ~ " + maxSpeed, maxSpeed - minSpeed < maxSpeed * 0.2f)
        // 速度不会掉到 0：中间那 5 帧没字也照样在走。
        assertTrue("没字的帧停住了，最低 " + minSpeed, minSpeed > maxSpeed * 0.5f)
        // 落后 = 出字速度 600px/s × 0.22s ≈ 132px，落在上下限之间。
        assertTrue("落后过小 " + minRemaining, minRemaining > StreamFollowMinLagPx * 0.5f)
        assertTrue("落后过大 " + maxRemaining, maxRemaining < StreamFollowMaxLagPx * 1.5f)
    }

    // 不同出字速度下，「落后多少秒」应该基本一致：
    // 快的模型像素上落后更多、慢的更少，但折成时间是同一个量感。
    @Test
    fun streamFollowLagIsConstantInSecondsAcrossSpeeds() {
        fun steadyLagSeconds(pixelsPerSecond: Float): Float {
            val frameSeconds = 1f / 60f
            var remainingPx = 0f
            var speed = 0f
            var smoothed = 0f
            var previousRemainingPx = 0f
            var previousStepPx = 0f
            repeat(600) {
                remainingPx += pixelsPerSecond * frameSeconds
                val contentSpeed = (
                    (remainingPx - previousRemainingPx + previousStepPx) / frameSeconds
                    ).coerceAtLeast(0f)
                previousRemainingPx = remainingPx
                val frame = advanceSpringFollow(
                    remainingPx = remainingPx,
                    contentSpeedPxPerSecond = contentSpeed,
                    scrollSpeedPxPerSecond = speed,
                    smoothedContentSpeedPxPerSecond = smoothed,
                    elapsedSeconds = frameSeconds,
                    maxSpeedPxPerSecond = 20000f,
                    maxFrameSeconds = 0.05f,
                    snapDistancePx = 0.75f,
                    minStepPx = 0f,
                )
                speed = frame.scrollSpeedPxPerSecond
                smoothed = frame.smoothedContentSpeedPxPerSecond
                remainingPx -= frame.stepPx
                previousStepPx = frame.stepPx
            }
            return remainingPx / pixelsPerSecond
        }
        // 慢模型（约 50 token/s）和快模型（约 200 token/s）各跑一遍。
        val slowSeconds = steadyLagSeconds(300f)
        val fastSeconds = steadyLagSeconds(1500f)
        assertTrue("慢速落后 " + slowSeconds + " 秒", abs(slowSeconds - StreamFollowLagSeconds) < 0.06f)
        assertTrue("快速落后 " + fastSeconds + " 秒", abs(fastSeconds - StreamFollowLagSeconds) < 0.06f)
    }

    @Test
    fun dockLandingSlowsDownAsItApproachesTheTopBar() {
        // 收尾曲线：速度随剩余距离单调递减，落点处归零。
        assertEquals(0f, dockLandingSpeedPxPerSecond(0f), 0.0001f)
        var previous = Float.MAX_VALUE
        var probe = 1200f
        while (probe >= 12f) {
            val speed = dockLandingSpeedPxPerSecond(probe)
            assertTrue("d=" + probe + " v=" + speed, speed < previous)
            previous = speed
            probe -= 12f
        }
        // 最后 240px 的耗时：按 60fps 逐帧推进，剩 3px 以内视为已贴住。
        var remaining = 240f
        var seconds = 0f
        var frames = 0
        while (remaining > 3f && frames < 600) {
            val step = (dockLandingSpeedPxPerSecond(remaining) / 60f).coerceAtMost(remaining)
            assertTrue("单帧不许越过落点", step <= remaining)
            remaining -= step
            seconds += 1f / 60f
            frames++
        }
        assertTrue("最后 240px 用了 " + seconds + " 秒", seconds > 0.45f && seconds < 0.7f)
    }
}
