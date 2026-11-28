package io.github.mangi.eta.agent.present

// fork 新增：`present_deliverables` 的工具 Schema（声明交付物通道）。
// 照 AgentAskQuestionToolCatalog / ImageGenToolCatalog 的写法：只声明形状，不放执行逻辑。

import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import org.json.JSONArray
import org.json.JSONObject

internal object PresentDeliverablesToolCatalog {
    const val TOOL_NAME = "present_deliverables"

    private const val DESCRIPTION =
        "本轮真实产出了文件或目录（尤其是一个目录、多个文件，或想让用户在回答末尾直接点开的成品）时，调用一次声明它们。" +
            "声明后界面会在本轮回答下方画成交付物卡片，并停止从正文里猜路径——所以正文不用再罗列这些路径。" +
            "目录也算交付物。path 必须是真实存在的绝对路径（也接受相对 /sdcard、/data/local/tmp/eta 的相对路径）；" +
            "不存在的路径会被丢弃，结果里会列出来，修正后可以重新调用。" +
            "这里声明的文件不受正文推导的扩展名黑名单限制（.kt、.py 之类只要确实交付了也能声明）。" +
            "只声明真正交给用户的成品，不要罗列中间产物、临时文件或仓库里的源码。"

    fun appendTo(tools: JSONArray) {
        val properties = JSONObject().put(
            "files",
            JSONObject()
                .put("type", "array")
                .put("minItems", 1)
                .put("description", "本轮交付物清单，一项一个对象；同一路径重复声明时以最后一次的说明为准。")
                .put(
                    "items",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "path",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "交付物的绝对路径（文件或目录）；相对路径按 /sdcard、/data/local/tmp/eta 解析。"),
                                )
                                .put(
                                    "description",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "一行说明，显示在卡片副标题位置；省略时自动显示类型与大小（目录显示条目数）。"),
                                ),
                        )
                        .put("required", JSONArray().put("path")),
                ),
        )
        tools.put(
            AgentToolSchema.function(
                name = TOOL_NAME,
                description = DESCRIPTION,
                parameters = JSONObject()
                    .put("type", "object")
                    .put("properties", properties)
                    .put("required", JSONArray().put("files")),
            ),
        )
    }
}
