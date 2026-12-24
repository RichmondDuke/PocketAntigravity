package com.agyclient.app.diag

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Handles saving downloaded Antigravity artifacts (Markdown, images, code, binary deliverables)
 * to device Downloads and sharing/opening via Android FileProvider.
 */
object ArtifactDownloader {

    fun sanitizeFileName(rawNameOrUri: String): String {
        val base = rawNameOrUri
            .removePrefix("file:///")
            .substringBefore('?')
            .substringBefore('#')
            .replace('\\', '/')
            .substringAfterLast('/')
            .trim()
        val cleaned = base.replace(Regex("[^A-Za-z0-9._\\-\\u4E00-\\u9FFF()]"), "_")
        return cleaned.ifBlank { "artifact_${System.currentTimeMillis() / 1000L}.txt" }
    }

    const val PREVIEW_AUTO_LOAD_MAX_BYTES = 5L * 1024L * 1024L
    const val SERVER_MAX_READ_FILE_BYTES = 20L * 1024L * 1024L

    private val PREVIEWABLE_TEXT_EXTENSIONS = setOf(
        "md", "markdown", "mdx", "txt", "log", "json", "jsonl", "xml", "html", "htm", "css",
        "csv", "tsv", "svg", "kt", "kts", "java", "py", "ts", "tsx", "js", "jsx", "mjs", "cjs",
        "rs", "go", "c", "cpp", "cc", "h", "hpp", "cs", "rb", "php", "swift", "dart", "sql",
        "sh", "bash", "zsh", "ps1", "bat", "cmd", "yaml", "yml", "toml", "ini", "cfg", "conf",
        "properties", "gradle", "proto", "diff", "patch", "gitignore", "env"
    )

    fun isImageFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    }

    fun isMarkdownFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("md", "markdown", "mdx")
    }

    fun isPreviewableFileName(name: String): Boolean {
        if (isImageFileName(name)) return true
        val cleanName = name.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('\\')
        val ext = cleanName.substringAfterLast('.', "").lowercase()
        if (ext in PREVIEWABLE_TEXT_EXTENSIONS) return true
        return guessMimeType(cleanName).startsWith("text/", ignoreCase = true)
    }

    fun shouldAutoLoadPreview(fileName: String, sizeBytes: Long): Boolean {
        if (!isPreviewableFileName(fileName)) return false
        return sizeBytes in 0L..PREVIEW_AUTO_LOAD_MAX_BYTES
    }

    fun guessMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "md", "markdown" -> "text/markdown"
            "txt", "log" -> "text/plain"
            "json" -> "application/json"
            "html", "htm" -> "text/html"
            "xml" -> "text/xml"
            "csv" -> "text/csv"
            "pdf" -> "application/pdf"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "7z" -> "application/x-7z-compressed"
            "rar" -> "application/vnd.rar"
            "tar" -> "application/x-tar"
            "gz" -> "application/gzip"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "kt", "java", "py", "ts", "tsx", "js", "jsx", "rs", "go", "c", "cpp", "h", "sh", "ps1", "yaml", "yml", "toml" ->
                "text/plain"
            else -> "application/octet-stream"
        }
    }

    fun decodeTextIfTextual(bytes: ByteArray, fileName: String): String? {
        if (bytes.isEmpty()) return ""
        if (isImageFileName(fileName)) return null
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in setOf("pdf", "apk", "zip", "gz", "tar", "jar", "dex", "so", "exe", "dll", "bin")) {
            return null
        }
        val probeLen = minOf(bytes.size, 8192)
        for (i in 0 until probeLen) {
            if (bytes[i] == 0.toByte()) return null
        }
        return runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }

    enum class ConflictResolution {
        OVERWRITE,
        RENAME
    }

    data class SaveDownloadResult(
        val displayPath: String,
        val fileName: String,
        val overwritten: Boolean = false,
        val renamedFromConflict: Boolean = false,
        val localUri: String = ""
    )

    private const val DOWNLOAD_SUBDIR = "PocketAntigravity"
    private const val DEFAULT_RELATIVE_PATH = "Download/$DOWNLOAD_SUBDIR"

    fun buildNumberedFileName(safeName: String, index: Int): String {
        if (index <= 0) return safeName
        val lastDot = safeName.lastIndexOf('.')
        val hasExtension = lastDot > 0 && lastDot < safeName.length - 1
        return if (hasExtension) {
            val base = safeName.substring(0, lastDot)
            val ext = safeName.substring(lastDot)
            "$base ($index)$ext"
        } else {
            "$safeName ($index)"
        }
    }

    fun pickUniqueFileName(
        safeName: String,
        exists: (String) -> Boolean
    ): String {
        if (!exists(safeName)) return safeName
        for (i in 1..999) {
            val candidate = buildNumberedFileName(safeName, i)
            if (!exists(candidate)) return candidate
        }
        return buildNumberedFileName(safeName, (System.currentTimeMillis() % 10000L).toInt() + 1000)
    }

    fun findExistingOwnedDownload(
        context: Context,
        fileName: String,
        expectedSizeBytes: Long
    ): SaveDownloadResult? {
        if (expectedSizeBytes <= 0L) return null
        val safeName = sanitizeFileName(fileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = findOwnedDownloadUri(context, safeName) ?: return null
            val size = runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.Downloads.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getLong(0) else -1L
                }
            }.getOrNull() ?: -1L
            if (size != expectedSizeBytes) return null
            val actualName = queryActualDisplayName(context, uri, safeName)
            return SaveDownloadResult(
                displayPath = "$DEFAULT_RELATIVE_PATH/$actualName",
                fileName = actualName,
                localUri = uri.toString()
            )
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, DOWNLOAD_SUBDIR)
        val file = File(dir, safeName)
        if (!file.exists() || file.length() != expectedSizeBytes) return null
        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
        }.getOrDefault(Uri.fromFile(file).toString())
        return SaveDownloadResult(
            displayPath = file.absolutePath,
            fileName = file.name,
            localUri = contentUri
        )
    }

    fun checkDownloadConflict(context: Context, fileName: String): String? {
        val safeName = sanitizeFileName(fileName)
        return if (downloadFileExists(context, safeName)) safeName else null
    }

    private fun downloadFileExists(context: Context, safeName: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (findOwnedDownloadUri(context, safeName) != null) return true
            @Suppress("DEPRECATION")
            val publicFile = File(
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DOWNLOAD_SUBDIR),
                safeName
            )
            return runCatching { publicFile.exists() }.getOrDefault(false)
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, DOWNLOAD_SUBDIR)
        return File(dir, safeName).exists()
    }

    private fun findOwnedDownloadUri(context: Context, safeName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.RELATIVE_PATH
        )
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ?"
        return runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                arrayOf(safeName),
                "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Downloads._ID)
                val relCol = cursor.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    if (idCol < 0) continue
                    val rel = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""
                    val normalizedRel = rel.replace('\\', '/').trimEnd('/')
                    if (normalizedRel.equals(DEFAULT_RELATIVE_PATH, ignoreCase = true) ||
                        normalizedRel.equals("${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBDIR", ignoreCase = true)
                    ) {
                        val id = cursor.getLong(idCol)
                        return@use Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString())
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun queryActualDisplayName(context: Context, uri: Uri, fallback: String): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return fallback
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else null
            }
        }.getOrNull() ?: fallback
    }

    private fun isMediaStoreCollisionError(t: Throwable): Boolean {
        if (t is SQLiteConstraintException) return true
        val msg = t.message.orEmpty().lowercase()
        return msg.contains("already exists") ||
            msg.contains("unique constraint") ||
            msg.contains("duplicate") ||
            msg.contains("failed to build unique file") ||
            msg.contains("collision")
    }

    fun saveToDownloads(
        context: Context,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = guessMimeType(fileName),
        conflictResolution: ConflictResolution = ConflictResolution.RENAME
    ): SaveDownloadResult = saveStreamToDownloads(
        context = context,
        fileName = fileName,
        mimeType = mimeType,
        conflictResolution = conflictResolution
    ) { os ->
        os.write(bytes)
    }

    fun copyFileToDownloads(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String = guessMimeType(fileName),
        conflictResolution: ConflictResolution = ConflictResolution.RENAME
    ): SaveDownloadResult = saveStreamToDownloads(
        context = context,
        fileName = fileName,
        mimeType = mimeType,
        conflictResolution = conflictResolution
    ) { os ->
        sourceFile.inputStream().use { input ->
            input.copyTo(os, bufferSize = 16 * 1024)
        }
    }

    private fun streamToMediaStoreUri(
        context: Context,
        uri: Uri,
        truncate: Boolean,
        writer: (OutputStream) -> Unit
    ) {
        val resolver = context.contentResolver
        if (truncate) {
            for (mode in arrayOf("wt", "rwt", "w")) {
                val opened = try {
                    resolver.openOutputStream(uri, mode)
                } catch (e: IllegalArgumentException) {
                    null
                } catch (e: UnsupportedOperationException) {
                    null
                }
                if (opened != null) {
                    opened.use { os ->
                        writer(os)
                        os.flush()
                    }
                    return
                }
            }
        } else {
            val opened = resolver.openOutputStream(uri)
            if (opened != null) {
                opened.use { os ->
                    writer(os)
                    os.flush()
                }
                return
            }
        }
        throw IllegalStateException(
            if (com.agyclient.app.i18n.AppI18n.isEnglish) "Failed to open output stream"
            else "无法打开输出流"
        )
    }

    fun saveStreamToDownloads(
        context: Context,
        fileName: String,
        mimeType: String = guessMimeType(fileName),
        conflictResolution: ConflictResolution = ConflictResolution.RENAME,
        writer: (OutputStream) -> Unit
    ): SaveDownloadResult {
        val safeName = sanitizeFileName(fileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver

            // 1. Try explicit overwrite on app-owned MediaStore entry when requested
            if (conflictResolution == ConflictResolution.OVERWRITE) {
                val existingUri = findOwnedDownloadUri(context, safeName)
                if (existingUri != null) {
                    val overwriteOk = try {
                        streamToMediaStoreUri(context, existingUri, truncate = true, writer = writer)
                        val updateValues = ContentValues().apply {
                            put(MediaStore.Downloads.MIME_TYPE, mimeType)
                            put(MediaStore.Downloads.IS_PENDING, 0)
                        }
                        runCatching { resolver.update(existingUri, updateValues, null, null) }
                        true
                    } catch (t: Throwable) {
                        if (t is SecurityException || t is FileNotFoundException || t is IllegalStateException || t is IOException) {
                            runCatching { resolver.delete(existingUri, null, null) }
                            false
                        } else {
                            throw t
                        }
                    }
                    if (overwriteOk) {
                        val actualName = queryActualDisplayName(context, existingUri, safeName)
                        return SaveDownloadResult(
                            displayPath = "$DEFAULT_RELATIVE_PATH/$actualName",
                            fileName = actualName,
                            overwritten = actualName == safeName,
                            renamedFromConflict = actualName != safeName,
                            localUri = existingUri.toString()
                        )
                    }
                }
            }

            // 2. Insert new entry (auto-numbering if already occupied or on MediaProvider collision)
            val startCandidate = if (conflictResolution == ConflictResolution.RENAME) {
                pickUniqueFileName(safeName) { downloadFileExists(context, it) }
            } else {
                safeName
            }
            var candidate = startCandidate
            var nextNum = 1
            val triedNames = HashSet<String>()
            var lastError: Throwable? = null
            repeat(30) { attempt ->
                if (attempt > 0) {
                    do {
                        candidate = buildNumberedFileName(safeName, nextNum++)
                    } while (nextNum < 1000 && (candidate in triedNames || downloadFileExists(context, candidate)))
                }
                triedNames.add(candidate)
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, candidate)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBDIR")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = try {
                    resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                } catch (t: Throwable) {
                    lastError = t
                    if (isMediaStoreCollisionError(t) || t is IllegalStateException || t is SecurityException) {
                        null
                    } else {
                        throw t
                    }
                }
                if (uri == null) {
                    return@repeat
                }
                try {
                    streamToMediaStoreUri(context, uri, truncate = false, writer = writer)
                    val finalizeValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, finalizeValues, null, null)
                    val actualName = queryActualDisplayName(context, uri, candidate)
                    return SaveDownloadResult(
                        displayPath = "$DEFAULT_RELATIVE_PATH/$actualName",
                        fileName = actualName,
                        overwritten = false,
                        renamedFromConflict = actualName != safeName,
                        localUri = uri.toString()
                    )
                } catch (t: Throwable) {
                    lastError = t
                    runCatching { resolver.delete(uri, null, null) }
                    if (!isMediaStoreCollisionError(t) && t !is IllegalStateException) {
                        throw t
                    }
                }
            }
            throw lastError ?: IllegalStateException(
                if (com.agyclient.app.i18n.AppI18n.isEnglish) "Failed to create file in system Downloads"
                else "无法在系统 Download 目录创建文件"
            )
        }

        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, DOWNLOAD_SUBDIR)
        dir.mkdirs()
        val finalName = if (conflictResolution == ConflictResolution.OVERWRITE) {
            safeName
        } else {
            pickUniqueFileName(safeName) { File(dir, it).exists() }
        }
        val target = File(dir, finalName)
        val existedBefore = target.exists()
        val tempFile = File(dir, ".$finalName.tmp")
        try {
            FileOutputStream(tempFile).use { fos ->
                writer(fos)
                fos.flush()
            }
            if (target.exists() && !target.delete()) {
                throw IOException("Failed to replace existing file: ${target.name}")
            }
            if (!tempFile.renameTo(target)) {
                tempFile.inputStream().use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                tempFile.delete()
            }
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target).toString()
        }.getOrDefault(Uri.fromFile(target).toString())
        return SaveDownloadResult(
            displayPath = target.absolutePath,
            fileName = finalName,
            overwritten = conflictResolution == ConflictResolution.OVERWRITE && existedBefore,
            renamedFromConflict = finalName != safeName,
            localUri = contentUri
        )
    }

    @Suppress("UNUSED_PARAMETER")
    fun createShareOrOpenIntentFromUri(
        context: Context,
        localUri: Uri,
        fileName: String,
        mimeType: String = guessMimeType(fileName),
        openView: Boolean = false
    ): Intent {
        val safeName = sanitizeFileName(fileName)
        return if (openView) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(localUri, mimeType)
                clipData = android.content.ClipData.newRawUri(safeName, localUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, localUri)
                putExtra(Intent.EXTRA_SUBJECT, safeName)
                clipData = android.content.ClipData.newRawUri(safeName, localUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooserTitle = if (com.agyclient.app.i18n.AppI18n.isEnglish) {
                "Share / Export Artifact: $safeName"
            } else {
                "分享或导出产物: $safeName"
            }
            Intent.createChooser(send, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    fun copyUriToUri(context: Context, sourceUri: Uri, destUri: Uri) {
        val resolver = context.contentResolver
        val ins = resolver.openInputStream(sourceUri)
            ?: throw IOException(
                if (com.agyclient.app.i18n.AppI18n.isEnglish) "Cannot read local file"
                else "无法读取本地已下载文件"
            )
        ins.use { input ->
            val out = resolver.openOutputStream(destUri)
                ?: throw IOException(
                    if (com.agyclient.app.i18n.AppI18n.isEnglish) "Cannot open destination file"
                    else "无法打开目标保存位置"
                )
            out.use { output ->
                input.copyTo(output, bufferSize = 16 * 1024)
                output.flush()
            }
        }
    }

    fun isApkFile(fileName: String, mimeType: String = ""): Boolean {
        return fileName.trim().lowercase().endsWith(".apk") ||
            mimeType.trim().equals("application/vnd.android.package-archive", ignoreCase = true)
    }

    fun copyLocalUriToFileProviderIntent(
        context: Context,
        localUri: Uri,
        fileName: String,
        mimeType: String = guessMimeType(fileName)
    ): Intent {
        val safeName = sanitizeFileName(fileName)
        val cacheDir = File(context.cacheDir, "shared_artifacts").apply { mkdirs() }
        val file = File(cacheDir, safeName)
        val ins = context.contentResolver.openInputStream(localUri)
            ?: throw IOException(
                if (com.agyclient.app.i18n.AppI18n.isEnglish) "Cannot read local file"
                else "无法读取本地已下载文件"
            )
        ins.use { input ->
            file.outputStream().use { output ->
                input.copyTo(output, bufferSize = 16 * 1024)
                output.flush()
            }
        }
        val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mimeType)
            clipData = android.content.ClipData.newRawUri(safeName, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun createShareOrOpenIntent(
        context: Context,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = guessMimeType(fileName),
        openView: Boolean = false
    ): Intent {
        val safeName = sanitizeFileName(fileName)
        val cacheDir = File(context.cacheDir, "shared_artifacts").apply { mkdirs() }
        val file = File(cacheDir, safeName)
        file.writeBytes(bytes)
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, file)
        return if (openView) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mimeType)
                clipData = android.content.ClipData.newRawUri(safeName, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, safeName)
                clipData = android.content.ClipData.newRawUri(safeName, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooserTitle = if (com.agyclient.app.i18n.AppI18n.isEnglish) {
                "Share / Export Artifact: $safeName"
            } else {
                "分享或导出产物: $safeName"
            }
            Intent.createChooser(send, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
