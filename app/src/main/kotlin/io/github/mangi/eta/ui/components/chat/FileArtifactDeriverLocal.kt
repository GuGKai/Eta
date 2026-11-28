package io.github.mangi.eta.ui.components.chat

// fork 挂载点：把 AI 回答正文里提到的本地文件路径推导成「文件卡片」数据。
// 纯 UI 层推导：不动数据库、不动 AgentEvent、不动工具执行器。
// 声明通道（present_deliverables）复用同一个 FileArtifactUi，见 PresentDeliverablesLocal。

import android.util.LruCache
import androidx.compose.runtime.Immutable
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一条文件卡片的数据：正文推导（本文件）与 `present_deliverables` 声明（PresentDeliverablesLocal）共用。
 * path 已解析为绝对路径；正文推导阶段目录被过滤，声明通道允许目录。
 */
@Immutable
data class FileArtifactUi(
    val path: String,
    val name: String,
    /** 小写扩展名，不含点；目录为空串。 */
    val extension: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    /** 声明通道给的一行说明；null 表示没有，卡片退回「类型 · 大小」。 */
    val description: String? = null,
) {
    val isImage: Boolean
        get() = !isDirectory && extension in FileArtifactDeriverLocal.IMAGE_EXTENSIONS
}

/**
 * 正文路径 → 文件卡片的推导器。
 *
 * 提取顺序按正文出现位置：Markdown 链接/图片目标、file:// URI、绝对路径、相对路径。
 * 每个候选先按需展开（相对路径依次试 /data/local/tmp/eta、/sdcard），再 stat 校验存在性；
 * 不存在的直接丢弃，因此正文里的普通英文斜杠词组不会误出卡。
 */
internal object FileArtifactDeriverLocal {
    /** 单条消息最多出卡的文件数。 */
    const val MAX_ARTIFACTS = 20

    /** 图片类扩展名：卡片行显示缩略图，点击走应用内预览。 */
    val IMAGE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "webp", "gif", "heic", "heif", "avif", "bmp",
    )

    /** 代码/配置类扩展名：正文提到也不出卡（.md/.txt/.html 等照常出卡）。 */
    private val BLOCKED_EXTENSIONS = setOf(
        "kt", "java", "py", "js", "jsx", "ts", "tsx", "c", "cc", "cpp", "h", "hpp",
        "go", "rs", "rb", "php", "swift", "m", "mm", "cs", "sh", "bash", "zsh", "pl",
        "lua", "sql", "css", "scss", "less", "vue", "json", "json5", "xml", "yaml",
        "yml", "toml", "ini", "cfg", "conf", "gradle", "kts", "pro", "properties",
        "mk", "cmake", "lock", "log",
    )

    /** 相对路径的解析根，按顺序尝试。 */
    private val RELATIVE_ROOTS = listOf("/data/local/tmp/eta", "/sdcard")

    /** 路径两端可能粘上的标点（正文里的句读、括号、引号）。 */
    private const val TRAILING_PUNCTUATION = "，。；：！？、）】》」”\"'`.,;:!?)]}>"

    private const val CACHE_SIZE = 8

    private val cache = LruCache<String, List<FileArtifactUi>>(CACHE_SIZE)

    /** 推导正文里的本地文件；同一份正文（content hash）命中缓存时不再重复 stat。 */
    suspend fun derive(content: String): List<FileArtifactUi> = withContext(Dispatchers.IO) {
        if (content.isBlank()) return@withContext emptyList()
        val cacheKey = fileArtifactSha256(content)
        cache.get(cacheKey)?.let { return@withContext it }
        val resolved = LinkedHashMap<String, FileArtifactUi>()
        for (raw in extractCandidates(content)) {
            if (resolved.size >= MAX_ARTIFACTS) break
            val artifact = statFirstExisting(raw) ?: continue
            if (!resolved.containsKey(artifact.path)) {
                resolved[artifact.path] = artifact
            }
        }
        val result = resolved.values.toList()
        cache.put(cacheKey, result)
        result
    }

    // ── 提取 ────────────────────────────────────────────────────────────

    private val FENCED_BLOCK_PATTERNS = listOf(
        Regex("(?s)```.*?```"),
        Regex("(?s)~~~.*?~~~"),
    )

    /** [标题](目标) / ![标题](目标)；目标可带 <> 包裹。 */
    private val MARKDOWN_LINK_REGEX = Regex("""!?\[[^\[\]\n]*]\(\s*<?([^()\s<>]+)>?\s*\)""")

    private val FILE_URI_REGEX = Regex("""file://[^\s<>"'`]+""")

    /** 绝对路径：不吃 URL（前一位是词字符或冒号时不算路径开头），不吃中文句读。 */
    private val ABSOLUTE_PATH_REGEX = Regex(
        """(?<![\w:/])/[^\s`"'<>()\[\]{}|*?，。；：！？、（）【】《》]+""",
    )

    /** 相对路径：至少带一级目录 + 扩展名，避免正文里的普通单词误判。 */
    private val RELATIVE_PATH_REGEX = Regex(
        """(?<![\w/.$~-])(?:[\w.\-\u4e00-\u9fff]+/)+[\w.\-\u4e00-\u9fff]+\.[A-Za-z0-9]{1,8}""",
    )

    private fun extractCandidates(content: String): List<String> {
        val body = stripFencedBlocks(content)
        val hits = ArrayList<Pair<Int, String>>()
        MARKDOWN_LINK_REGEX.findAll(body).forEach { hits.add(it.range.first to it.groupValues[1]) }
        FILE_URI_REGEX.findAll(body).forEach { hits.add(it.range.first to it.value) }
        ABSOLUTE_PATH_REGEX.findAll(body).forEach { hits.add(it.range.first to it.value) }
        RELATIVE_PATH_REGEX.findAll(body).forEach { hits.add(it.range.first to it.value) }
        hits.sortBy { it.first }
        return hits.map { it.second.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /** fenced 代码块里的路径不算，整体换成换行保持其余位置关系。 */
    private fun stripFencedBlocks(content: String): String {
        var body = content
        for (pattern in FENCED_BLOCK_PATTERNS) body = pattern.replace(body, "\n")
        return body
    }

    // ── 校验 ────────────────────────────────────────────────────────────

    private fun statFirstExisting(raw: String): FileArtifactUi? {
        val normalized = normalizeCandidate(raw)
        if (normalized.isEmpty()) return null
        val candidates = if (normalized.startsWith("/")) {
            listOf(normalized)
        } else {
            RELATIVE_ROOTS.map { root -> "$root/$normalized" }
        }
        for (candidate in candidates) {
            stat(candidate)?.let { return it }
        }
        return null
    }

    private fun normalizeCandidate(raw: String): String {
        var value = raw.trim()
        val fromFileUri = value.startsWith("file://", ignoreCase = true)
        if (fromFileUri) value = value.substring("file://".length)
        value = value.trimStart { char -> char == '<' || char == '(' || char == '"' || char == '\'' }
        value = value.trimEnd { char -> char.isWhitespace() || char in TRAILING_PUNCTUATION }
        if (value.isEmpty()) return ""
        if (fromFileUri && !value.startsWith("/")) {
            // 标准 file:///abs 去掉前缀后已经是 /abs；只有 file://host/path 这种才需要取路径段。
            value = "/" + value.substringAfter('/', "")
        }
        return value
    }

    private fun stat(path: String): FileArtifactUi? {
        val file = File(path)
        if (!file.exists()) return null
        // 只给文件出卡：目录不出卡（2026-11-27 用户定）。卡片与动作里的目录分支留作防御。
        if (file.isDirectory) return null
        val extension = file.extension.lowercase(Locale.ROOT)
        if (extension in BLOCKED_EXTENSIONS) return null
        val size = runCatching { file.length() }.getOrDefault(0L)
        val displayName = file.name.takeIf { it.isNotBlank() } ?: file.absolutePath
        return FileArtifactUi(
            path = file.absolutePath,
            name = displayName,
            extension = extension,
            sizeBytes = size,
            isDirectory = false,
        )
    }
}

/** 卡片缓存键与 cache 目录兜底复制都用它：内容/路径的 sha256（小写十六进制）。 */
internal fun fileArtifactSha256(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    val builder = StringBuilder(digest.size * 2)
    for (b in digest) {
        builder.append(HEX_DIGITS[(b.toInt() shr 4) and 0x0F])
        builder.append(HEX_DIGITS[b.toInt() and 0x0F])
    }
    return builder.toString()
}

private const val HEX_DIGITS = "0123456789abcdef"
