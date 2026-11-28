package io.github.mangi.eta.ui.components.chat

// fork 挂载点：文件卡片的动作集合（打开文件 / 打开所在位置 / 复制到 Download/Eta）。
// 走 FileProvider + 系统 ACTION_VIEW，以及 ColorOS 文件管理器的专有 BROWSER_FILE intent；
// 不经过画布分流，直接 startActivity + FLAG_ACTIVITY_NEW_TASK。

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.mangi.eta.R
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object FileArtifactActionsLocal {
    private const val FILE_PROVIDER_SUFFIX = ".fileprovider"
    private const val FILE_MANAGER_PACKAGE = "com.coloros.filemanager"
    private const val FILE_MANAGER_ACTIVITY = "com.oplus.filebrowser.FileBrowserActivity"
    private const val ACTION_BROWSER_FILE = "oplus.intent.action.filemanager.BROWSER_FILE"
    private const val ACTION_BROWSER_FILE_FALLBACK = "oppo.filemanager.intent.action.BROWSER_FILE"
    private const val EXTRA_CURRENT_DIR = "CurrentDir"
    private const val EXTRA_CURRENT_FILE_PATH = "CurrentFilePath"
    private const val EXTRA_TITLE = "TITLE"
    private const val EXTRA_FROM_DETAIL = "fromDetail"
    private const val DOWNLOAD_SUB_DIR = "Download/Eta/"
    private const val DOWNLOAD_SUB_FOLDER = "Eta"
    private const val CACHE_COPY_DIR = "artifacts/open"
    private const val DEFAULT_MIME_TYPE = "application/octet-stream"

    /** 共享存储判定：/sdcard/、/storage/emulated/0/ 以及任何 /storage/<卷>/ 都算。 */
    private val REMOVABLE_VOLUME_REGEX = Regex("""^/storage/(?![Ee]mulated/)(?![Ss]elf/)[0-9A-Za-z-]+/.+""")

    private val MIME_BY_EXTENSION = mapOf(
        "pdf" to "application/pdf",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "bmp" to "image/bmp",
        "txt" to "text/plain",
        "md" to "text/plain",
        "csv" to "text/csv",
        "html" to "text/html",
        "htm" to "text/html",
        "epub" to "application/epub+zip",
        "apk" to "application/vnd.android.package-archive",
        "zip" to "application/zip",
        "rar" to "application/vnd.rar",
        "7z" to "application/x-7z-compressed",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "flac" to "audio/flac",
        "mp4" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
    )

    fun mimeTypeForExtension(extension: String): String {
        if (extension.isBlank()) return DEFAULT_MIME_TYPE
        MIME_BY_EXTENSION[extension]?.let { return it }
        return runCatching {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        }.getOrNull() ?: DEFAULT_MIME_TYPE
    }

    /** 单击行：打开文件；目录等同「打开所在位置」。 */
    suspend fun openFile(context: Context, artifact: FileArtifactUi) {
        val appContext = context.applicationContext ?: context
        if (artifact.isDirectory) {
            reveal(appContext, artifact)
            return
        }
        val uri = runCatching { contentUri(appContext, File(artifact.path)) }.getOrNull()
        if (uri == null) {
            toast(appContext, R.string.local_file_card_no_app)
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeTypeForExtension(artifact.extension))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            clipData = ClipData.newRawUri(artifact.name, uri)
        }
        if (intent.resolveActivity(appContext.packageManager) == null) {
            toast(appContext, R.string.local_file_card_no_app)
            return
        }
        runCatching { appContext.startActivity(intent) }
            .onFailure { toast(appContext, R.string.local_file_card_no_app) }
    }

    /** 行尾按钮：打开所在位置。非共享存储的普通文件先复制副本到 Download/Eta。 */
    suspend fun reveal(context: Context, artifact: FileArtifactUi) {
        val appContext = context.applicationContext ?: context
        val path = artifact.path
        if (artifact.isDirectory || isSharedStoragePath(path)) {
            launchBrowserFile(appContext, path)
            return
        }
        val copy = copyToDownloadEta(appContext, File(path))
        if (copy == null) {
            toast(appContext, R.string.local_file_card_reveal_failed)
            copyPathToClipboard(appContext, path)
            return
        }
        toast(appContext, R.string.local_file_card_copy_toast)
        launchBrowserFile(appContext, copy.absolutePath)
    }

    private fun isSharedStoragePath(path: String): Boolean =
        path.startsWith("/sdcard/") ||
            path.startsWith("/storage/emulated/0/") ||
            REMOVABLE_VOLUME_REGEX.matches(path)

    private fun launchBrowserFile(context: Context, path: String) {
        val primary = browserFileIntent(ACTION_BROWSER_FILE, path)
        val fallback = browserFileIntent(ACTION_BROWSER_FILE_FALLBACK, path)
        val launched = runCatching { context.startActivity(primary) }.isSuccess ||
            runCatching { context.startActivity(fallback) }.isSuccess
        if (!launched) {
            toast(context, R.string.local_file_card_reveal_failed)
            copyPathToClipboard(context, path)
        }
    }

    // ColorOS 文件管理器协议（逆向自其自身「打开所在位置」）：
    // CurrentDir 传目录、CurrentFilePath 传待定位文件、TITLE 是顶栏标题
    // （缺省显示「全部文件」，容易被误认为跳到了首页）；fromDetail=true 才会高亮定位。
    private fun browserFileIntent(action: String, path: String): Intent {
        val file = File(path)
        val canonicalPath = runCatching { file.canonicalPath }.getOrDefault(path)
        val dirFile = if (file.isDirectory) file else file.parentFile
        val dirPath = dirFile?.let { runCatching { it.canonicalPath }.getOrNull() } ?: canonicalPath
        val storageRoot = runCatching {
            Environment.getExternalStorageDirectory().canonicalPath
        }.getOrNull()
        return Intent(action).apply {
            setClassName(FILE_MANAGER_PACKAGE, FILE_MANAGER_ACTIVITY)
            putExtra(EXTRA_CURRENT_DIR, dirPath)
            if (!file.isDirectory) {
                putExtra(EXTRA_CURRENT_FILE_PATH, canonicalPath)
            }
            val dirName = dirFile?.name.orEmpty()
            if (dirName.isNotBlank() && dirPath != storageRoot) {
                putExtra(EXTRA_TITLE, dirName)
            }
            putExtra(EXTRA_FROM_DETAIL, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }

    /** FileProvider 白名单之外的路径（如 /data/local/tmp、应用私有目录）先复制进 cacheDir。 */
    private suspend fun contentUri(context: Context, file: File): Uri {
        val authority = "${context.packageName}$FILE_PROVIDER_SUFFIX"
        val direct = runCatching { FileProvider.getUriForFile(context, authority, file) }
        direct.getOrNull()?.let { return it }
        val cacheCopy = copyToShareCache(context, file)
        return FileProvider.getUriForFile(context, authority, cacheCopy)
    }

    private suspend fun copyToShareCache(context: Context, source: File): File = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "$CACHE_COPY_DIR/${fileArtifactSha256(source.absolutePath)}")
        val target = File(folder, source.name)
        if (!target.exists() || target.length() != source.length()) {
            folder.mkdirs()
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        target
    }

    /** 用 MediaStore 事务把副本写进 Download/Eta/；同名时系统会自动追加 (1)(2)。 */
    private suspend fun copyToDownloadEta(context: Context, source: File): File? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                put(
                    MediaStore.MediaColumns.MIME_TYPE,
                    mimeTypeForExtension(source.extension.lowercase(Locale.ROOT)),
                )
                put(MediaStore.MediaColumns.RELATIVE_PATH, DOWNLOAD_SUB_DIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: return@runCatching null
            val copied = runCatching {
                val output = resolver.openOutputStream(uri) ?: error("openOutputStream returned null")
                output.use { stream ->
                    source.inputStream().use { input -> input.copyTo(stream) }
                }
            }
            if (copied.isFailure) {
                runCatching { resolver.delete(uri, null, null) }
                return@runCatching null
            }
            val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            runCatching { resolver.update(uri, publish, null, null) }
            val actualName = runCatching {
                resolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull() ?: source.name
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            File(File(downloads, DOWNLOAD_SUB_FOLDER), actualName)
        }.getOrNull()
    }

    private fun toast(context: Context, messageRes: Int) {
        runCatching { Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show() }
    }

    private fun copyPathToClipboard(context: Context, path: String) {
        runCatching {
            val manager = context.getSystemService(ClipboardManager::class.java) ?: return@runCatching
            manager.setPrimaryClip(ClipData.newPlainText(path, path))
        }
    }
}
