package io.github.mangi.eta.agent.present

// fork 新增：`present_deliverables` 声明的交付物负载（工具 → 聊天界面卡片）。
// 走 AI 生图那条既有通道（ToolResult.command / AgentEvent.ToolFinished.command），
// 零协议破坏、零数据库迁移：工具消息本来就带着 command 落库，历史会话可原样回放。

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 一次 `present_deliverables` 调用声明的交付物清单；path 一律是校验过存在性的绝对路径。 */
@Immutable
@Serializable
internal data class PresentDeliverablesPayload(
    val version: Int = VERSION,
    val files: List<DeliveredFile> = emptyList(),
) {
    /** 单个交付物：路径 + 可选的一行说明（说明为空时卡片退回「类型 · 大小」）。 */
    @Immutable
    @Serializable
    data class DeliveredFile(
        val path: String,
        val description: String? = null,
    )

    fun encode(): String = json.encodeToString(this)

    companion object {
        const val VERSION = 1

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** 解不出（不是本工具的负载、被截断、旧格式）返回 null，调用方据此保持「本轮无声明」。 */
        fun decode(raw: String?): PresentDeliverablesPayload? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            return runCatching {
                json.decodeFromString<PresentDeliverablesPayload>(trimmed)
            }.getOrNull()
        }
    }
}
