package io.github.mangi.eta.ui.components.chat

// fork 挂载点：把 `present_deliverables` 声明的交付物挂到「回答最下方」的文件卡片上。
// 上游只留几处一行调用（AgentRunMessageProjector.finalizeText、AgentConversationStore 的两处加载、
// AgentMessageUi.declaredDeliverables 字段），解码、合并、挂载与目录条目计数都在本文件。
//
// 为什么挂投影而不是工具行原位：工具调用发生在最终正文之前，卡片要出现在回答末尾，
// 只能在回答定稿（RunFinished / RunFailed）与历史加载时把声明搬到目标消息上。

import io.github.mangi.eta.agent.present.PresentDeliverablesPayload
import io.github.mangi.eta.agent.present.PresentDeliverablesToolCatalog
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import java.io.File
import java.util.Locale

internal object PresentDeliverablesLocal {
    /** 工具消息 id 里分隔 runId 的固定片段（见 AgentRunMessageProjector.toolActivityMessageId）。 */
    private const val TOOL_ID_SEPARATOR = "-tool-"

    /** AI 消息 id 的固定前缀（见 AgentRunMessageProjector.assistantMessagePrefix）。 */
    private const val ASSISTANT_ID_PREFIX = "assistant-"

    /**
     * 工具负载 → 卡片数据。null 表示这条 command 不是本工具的负载（本轮无声明）；
     * 空列表表示声明过但文件全都不在了（本轮仍然关闭正文推导，不出卡）。
     */
    fun declaredArtifacts(command: String?): List<FileArtifactUi>? {
        val payload = PresentDeliverablesPayload.decode(command) ?: return null
        val merged = LinkedHashMap<String, FileArtifactUi>()
        for (file in payload.files) {
            val artifact = resolve(file.path, file.description) ?: continue
            merged[artifact.path] = artifact
        }
        return merged.values.toList()
    }

    /** 把本轮声明的交付物挂到最后一条 AI 回答上；其余同轮回答上的旧声明清掉，避免回放后重复出卡。 */
    fun attachDeclared(
        runId: String,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        if (runId.isBlank()) return messages
        val declarations = messages.filterIsInstance<ToolActivityMessageUi>()
            .filter { message ->
                message.toolName == PresentDeliverablesToolCatalog.TOOL_NAME &&
                    message.id.startsWith("$runId$TOOL_ID_SEPARATOR")
            }
            .mapNotNull { message -> declaredArtifacts(message.command) }
        // 一次都没声明过 → 保持 null，本轮继续走正文推导；
        // 声明过但文件后来都不在了 → 挂空列表，卡片不出，也不回退推导。
        if (declarations.isEmpty()) return messages
        val declared = mergeDeclarations(declarations)
        val targetIndex = messages.indexOfLast { message ->
            message is AgentMessageUi && isAssistantMessageForRun(message.id, runId)
        }
        if (targetIndex < 0) return messages
        return messages.mapIndexed { index, message ->
            if (message !is AgentMessageUi) {
                message
            } else if (index == targetIndex) {
                message.copy(declaredDeliverables = declared)
            } else if (message.declaredDeliverables != null && isAssistantMessageForRun(message.id, runId)) {
                message.copy(declaredDeliverables = null)
            } else {
                message
            }
        }
    }

    /** 历史加载的统一入口：按 run 分组，把已落库的声明回挂到对应回答上。 */
    fun attachAll(messages: List<AgentChatMessageUi>): List<AgentChatMessageUi> {
        val runIds = messages.filterIsInstance<ToolActivityMessageUi>()
            .filter { it.toolName == PresentDeliverablesToolCatalog.TOOL_NAME }
            .mapNotNull { runIdOf(it.id) }
            .distinct()
        if (runIds.isEmpty()) return messages
        return runIds.fold(messages) { acc, runId -> attachDeclared(runId, acc) }
    }

    /** 目录一层的条目数；读不了（无权限、已删除）返回 null，卡片只显示「文件夹」。 */
    fun countFolderChildren(path: String): Int? =
        runCatching { File(path).list()?.size }.getOrNull()

    // ── 内部 ────────────────────────────────────────────────────────────

    private fun mergeDeclarations(declarations: List<List<FileArtifactUi>>): List<FileArtifactUi> {
        val merged = LinkedHashMap<String, FileArtifactUi>()
        for (files in declarations) {
            for (artifact in files) {
                // 同 path 后声明的覆盖先前的，顺序按首次出现。
                merged[artifact.path] = artifact
            }
        }
        return merged.values.toList()
    }

    private fun resolve(path: String, description: String?): FileArtifactUi? {
        val file = File(path)
        if (path.isBlank() || !file.exists()) return null
        val isDirectory = file.isDirectory
        val extension = if (isDirectory) "" else file.extension.lowercase(Locale.ROOT)
        return FileArtifactUi(
            path = file.absolutePath,
            name = file.name.takeIf { it.isNotBlank() } ?: file.absolutePath,
            extension = extension,
            sizeBytes = if (isDirectory) 0L else runCatching { file.length() }.getOrDefault(0L),
            isDirectory = isDirectory,
            description = description?.takeIf { it.isNotBlank() },
        )
    }

    private fun runIdOf(toolMessageId: String): String? {
        val index = toolMessageId.indexOf(TOOL_ID_SEPARATOR)
        return if (index <= 0) null else toolMessageId.substring(0, index)
    }

    private fun isAssistantMessageForRun(messageId: String, runId: String): Boolean =
        messageId == ASSISTANT_ID_PREFIX + runId ||
            messageId.startsWith("$ASSISTANT_ID_PREFIX$runId-")
}
