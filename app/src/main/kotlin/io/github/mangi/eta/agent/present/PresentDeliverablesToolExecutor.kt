package io.github.mangi.eta.agent.present

// fork 新增：`present_deliverables` 的执行器。
// 只做一件事：逐个校验路径存在性（目录允许、不做扩展名黑名单过滤），
// 把有效的组装成 PresentDeliverablesPayload 塞进 ToolResult.command，
// 并在给模型看的 content 里点名被丢弃的路径，方便它修正后重新声明。

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal object PresentDeliverablesToolExecutor {
    /** 单次最多声明的交付物数量；超出部分丢弃并列进结果，避免一张卡无限长。 */
    private const val MAX_FILES = 30

    private const val MAX_DESCRIPTION_CHARS = 120

    /** 相对路径的解析根，与正文推导（FileArtifactDeriverLocal）保持同一套。 */
    private val RELATIVE_ROOTS = listOf("/data/local/tmp/eta", "/sdcard")

    /** 模型常把路径裹在引号或反引号里。 */
    private const val TRIM_CHARS = "\"'`<>"

    fun execute(args: JSONObject): AgentModelClient.ToolResult {
        val rawFiles = args.optJSONArray("files")
        if (rawFiles == null || rawFiles.length() == 0) {
            return AgentModelClient.ToolResult(
                content = errorJson("INVALID_ARGUMENT", "files 不能为空：至少要声明一个交付物的 path"),
            )
        }
        // LinkedHashMap 保持声明顺序，同 path 后声明的 description 覆盖先前的。
        val kept = LinkedHashMap<String, String?>()
        val missing = ArrayList<String>()
        val overflow = ArrayList<String>()
        for (index in 0 until rawFiles.length()) {
            val item = rawFiles.optJSONObject(index) ?: continue
            val raw = item.optString("path").trim()
            if (raw.isEmpty()) continue
            val resolved = resolveExisting(raw)
            if (resolved == null) {
                missing += raw
                continue
            }
            if (resolved !in kept && kept.size >= MAX_FILES) {
                overflow += raw
                continue
            }
            kept[resolved] = item.optString("description").trim()
                .takeIf { it.isNotEmpty() }
                ?.take(MAX_DESCRIPTION_CHARS)
        }

        if (kept.isEmpty()) {
            // 一个都没落地：不产出 payload（command 留空），本轮照常走正文推导。
            return AgentModelClient.ToolResult(content = zeroValidJson(missing))
        }

        val payload = PresentDeliverablesPayload(
            files = kept.map { (path, description) ->
                PresentDeliverablesPayload.DeliveredFile(path = path, description = description)
            },
        )
        return AgentModelClient.ToolResult(
            content = successJson(declared = kept.size, missing = missing, overflow = overflow),
            command = payload.encode(),
        )
    }

    /** 返回校验通过的绝对路径；文件与目录都算有效，扩展名一律不拦。 */
    private fun resolveExisting(raw: String): String? {
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return null
        val candidates = if (normalized.startsWith("/")) {
            listOf(normalized)
        } else {
            RELATIVE_ROOTS.map { root -> "$root/$normalized" }
        }
        for (candidate in candidates) {
            val file = File(candidate)
            if (!file.exists()) continue
            return runCatching { file.absolutePath }.getOrDefault(candidate)
        }
        return null
    }

    private fun normalize(raw: String): String {
        var value = raw.trim()
        if (value.startsWith("file://", ignoreCase = true)) {
            value = value.substring("file://".length)
            // 标准 file:///abs 去掉前缀后已经是 /abs；只有 file://host/path 才需要取路径段。
            if (!value.startsWith("/")) value = "/" + value.substringAfter('/', "")
        }
        return value.trim { it in TRIM_CHARS || it.isWhitespace() }
    }

    private fun successJson(declared: Int, missing: List<String>, overflow: List<String>): String {
        val message = buildString {
            append("已声明 $declared 个交付物，卡片会显示在本轮回答下方，正文里不必再罗列这些路径。")
            if (missing.isNotEmpty()) {
                append("以下路径不存在被丢弃：")
                append(missing.joinToString("、"))
                append("。")
            }
            if (overflow.isNotEmpty()) {
                append("超出单次 $MAX_FILES 个上限被丢弃：")
                append(overflow.joinToString("、"))
                append("。")
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", PresentDeliverablesToolCatalog.TOOL_NAME)
            .put("declared", declared)
            .put("dropped", JSONArray(missing))
            .put("message", message)
            .toString()
    }

    private fun zeroValidJson(missing: List<String>): String {
        val message = buildString {
            append("本次声明零个有效：")
            append(missing.joinToString("、").ifEmpty { "（没有可用的 path）" })
            append(" 都不存在。卡片不会显示，本轮仍按正文里出现的路径推导；请修正路径后重新调用。")
        }
        return JSONObject()
            .put("ok", false)
            .put("code", "DELIVERABLE_NOT_FOUND")
            .put("tool", PresentDeliverablesToolCatalog.TOOL_NAME)
            .put("declared", 0)
            .put("dropped", JSONArray(missing))
            .put("message", message)
            .toString()
    }

    private fun errorJson(code: String, message: String): String =
        JSONObject()
            .put("ok", false)
            .put("code", code)
            .put("message", message)
            .toString()
}
