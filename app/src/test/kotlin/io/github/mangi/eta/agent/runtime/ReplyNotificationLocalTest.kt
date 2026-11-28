package io.github.mangi.eta.agent.runtime

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import io.github.mangi.eta.AppForegroundState
import io.github.mangi.eta.agent.voice.EtaAssistantOverlayService
import io.github.mangi.eta.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ReplyNotificationLocalTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    @After
    fun tearDown() {
        AppForegroundState.setAssistantOverlayVisible(false)
        manager.cancelAll()
    }

    @Test
    fun replyNotificationNeverOccupiesParallelExecutionCardIds() {
        // 1107 起是执行服务的并行卡片：1107、1108、1109……，最多 8 个 run。
        // 旧实现固定用 1108，先结束的任务发出的「回复完成」会被执行服务当成过期卡片撤回。
        val executionCardIds = 1107..(1107 + 8)
        listOf(
            Triple("run-a", null, null),
            Triple("run-b", "conversation-1", null),
            Triple("run-c", null, "assistant:key"),
        ).forEach { (runId, conversationId, overlayKey) ->
            val id = ReplyNotificationLocal.notificationIdFor(runId, conversationId, overlayKey)
            assertTrue("通知 ID $id 撞上了执行卡片区间", id !in executionCardIds)
            // 也不能撞上其它固定前台服务/任务通知。
            assertTrue(id !in setOf(1110, 1111, 1124, 4203, 4204))
        }
    }

    @Test
    fun distinctConversationsGetDistinctNotificationsAndIntents() {
        ReplyNotificationLocal.notifyCompleted(context, runId = "run-1", conversationId = "conv-1", content = "第一条回复")
        ReplyNotificationLocal.notifyCompleted(context, runId = "run-2", conversationId = "conv-2", content = "第二条回复")

        val active = manager.activeNotifications
        assertEquals(2, active.size)
        val intents = active.map { shadowOf(it.notification.contentIntent).savedIntent }
        val conversationIds = intents.map { it.getStringExtra(MainActivity.EXTRA_CONVERSATION_ID) }
        assertEquals(setOf("conv-1", "conv-2"), conversationIds.toSet())
        intents.forEach { assertEquals(MainActivity.ACTION_OPEN_CONVERSATION_ID, it.action) }
    }

    @Test
    fun sameConversationReusesNotificationAcrossRuns() {
        val first = ReplyNotificationLocal.notificationIdFor("run-1", "conv-1", null)
        val second = ReplyNotificationLocal.notificationIdFor("run-2", "conv-1", null)
        assertEquals(first, second)

        ReplyNotificationLocal.notifyCompleted(context, runId = "run-1", conversationId = "conv-1", content = "旧回复")
        ReplyNotificationLocal.notifyCompleted(context, runId = "run-2", conversationId = "conv-1", content = "新回复")
        assertEquals(1, manager.activeNotifications.size)
    }

    @Test
    fun assistantOverlayTargetOpensAssistantConversation() {
        ReplyNotificationLocal.notifyCompleted(
            context,
            runId = "run-3",
            overlayConversationKey = "assistant:key",
            content = "浮窗会话的回复",
        )
        val notification = manager.activeNotifications.single().notification
        val intent = shadowOf(notification.contentIntent).savedIntent
        assertEquals(EtaAssistantOverlayService.ACTION_OPEN_CONVERSATION, intent.action)
        assertEquals("assistant:key", intent.getStringExtra(EtaAssistantOverlayService.EXTRA_CONVERSATION_KEY))
    }

    @Test
    fun visibleSurfaceSkipsNotification() {
        AppForegroundState.setAssistantOverlayVisible(true)
        ReplyNotificationLocal.notifyCompleted(context, runId = "run-4", conversationId = "conv-4", content = "用户正看着")
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test
    fun runsWithoutConversationStillDoNotCollide() {
        val a = ReplyNotificationLocal.notificationIdFor("run-a", null, null)
        val b = ReplyNotificationLocal.notificationIdFor("run-b", null, null)
        assertNotEquals(a, b)
    }
}
