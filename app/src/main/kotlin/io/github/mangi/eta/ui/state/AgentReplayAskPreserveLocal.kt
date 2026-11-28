package io.github.mangi.eta.ui.state

import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi

/**
 * fork 挂载点：运行回放（reattach / 检查点恢复）时保留提问卡片消息。
 *
 * 卡片 id 形如 assistant-<runId>-ask-<toolCallId>，resetForReplay 原本会把它
 * 连同其他 assistant 消息一起删掉，回放事件再用 askAnswer=null 重建，
 * 已答状态因此丢失并在下一次持久化时被写回 NULL。保留原消息后，
 * appendAskCard 的同 id 去重会跳过重建，卡片与答案原样保留。
 */
internal object AgentReplayAskPreserveLocal {

    fun shouldPreserveDuringReplay(message: AgentChatMessageUi): Boolean =
        message is AgentMessageUi && message.askCard != null
}
