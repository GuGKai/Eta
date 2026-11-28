package io.github.mangi.eta.agent.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.mangi.eta.AppForegroundState
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.EtaAssistantOverlayService
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.ui.MainActivity

/**
 * 回复完成通知（fork 挂载点）。
 *
 * 将逻辑从 [AgentRuntimeService] 抽离，并将通知 ID 独立到专用高段位命名空间，
 * 避免与 [AgentExecutionService] 并发任务卡片（1107, 1108, 1109...）碰撞：
 * 并行任务先结束一个时，[AgentExecutionService] 节流尾发或下线清理会 cancel 旧的 1108 卡片，
 * 若回复完成通知也固定用 1108，就会被直接撤回或被 ongoing 卡片状态污染。
 * 同时按会话/run 派生通知 ID 与 PendingIntent requestCode，避免多任务先后结束时互相覆盖。
 */
internal object ReplyNotificationLocal {
    private const val CHANNEL_ID = "eta_reply_done"
    private const val PREVIEW_LIMIT = 60
    // 高位命名空间：与 AskNotificationManager (0x4153xxxx) 同样避开 1107..4204 等低位前台服务 ID。
    // 0x5250 = "RP" (Reply)
    private const val ID_PREFIX = 0x52500000
    private const val ID_MASK = 0xFFFF

    /** 同一会话的完成通知复用同一条（新回复替换旧预览）；不同会话互不覆盖。 */
    internal fun notificationIdFor(
        runId: String,
        conversationId: String?,
        overlayConversationKey: String?,
    ): Int = ID_PREFIX or (targetKey(runId, conversationId, overlayConversationKey).hashCode() and ID_MASK)

    /** requestCode 与通知 ID 同源；把入口类型并入 key，避免会话 ID 与浮层 key 恰好同串时串 Intent。 */
    internal fun openRequestCodeFor(
        runId: String,
        conversationId: String?,
        overlayConversationKey: String?,
    ): Int = ID_PREFIX or (targetKey(runId, conversationId, overlayConversationKey).hashCode() and ID_MASK)

    private fun targetKey(runId: String, conversationId: String?, overlayConversationKey: String?): String =
        conversationId?.let { "conv:$it" }
            ?: overlayConversationKey?.let { "overlay:$it" }
            ?: "run:$runId"

    fun notifyCompleted(
        context: Context,
        runId: String,
        conversationId: String? = null,
        overlayConversationKey: String? = null,
        content: String,
    ) {
        // 用户此刻能直接读到回复（Eta 本体界面，或语音唤醒的助理浮窗）时不发通知；
        // 只有浮窗已经收起、回答落在用户看不到的地方（关窗后台续跑）才提醒。
        if (AppForegroundState.hasVisibleSurface) return
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.execution_reply_done_channel),
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
            val body = MarkdownTextStripper.strip(content)
            // CLEAR_TOP + SINGLE_TOP 让已有界面走 onNewIntent 复用，避免叠出第二个会话页。
            val openIntent = Intent(context, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .apply {
                    when {
                        conversationId != null -> {
                            action = MainActivity.ACTION_OPEN_CONVERSATION_ID
                            putExtra(MainActivity.EXTRA_CONVERSATION_ID, conversationId)
                        }
                        overlayConversationKey != null -> {
                            action = EtaAssistantOverlayService.ACTION_OPEN_CONVERSATION
                            putExtra(
                                EtaAssistantOverlayService.EXTRA_CONVERSATION_KEY,
                                overlayConversationKey,
                            )
                        }
                    }
                }
            val open = PendingIntent.getActivity(
                context,
                openRequestCodeFor(runId, conversationId, overlayConversationKey),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val preview = body.take(PREVIEW_LIMIT)
                .ifBlank { context.getString(R.string.execution_reply_done_fallback) }
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.execution_reply_done_title))
                .setContentText(preview)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            manager.notify(notificationIdFor(runId, conversationId, overlayConversationKey), notification)
        }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_reply_notification_failed") {
                "Agent reply notification failed: type=${throwable.safeLogType()}"
            }
        }
    }
}
