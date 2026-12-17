package com.agyclient.app.diag

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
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

    fun isImageFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    }

    fun isMarkdownFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("md", "markdown", "mdx")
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

    fun saveToDownloads(
        context: Context,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = guessMimeType(fileName)
    ): String {
        val safeName = sanitizeFileName(fileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PocketAntigravity")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException(
                    if (com.agyclient.app.i18n.AppI18n.isEnglish) "Failed to create file in system Downloads"
                    else "无法在系统 Download 目录创建文件"
                )
            try {
                resolver.openOutputStream(uri)?.use { os ->
                    os.write(bytes)
                    os.flush()
                } ?: throw IllegalStateException(
                    if (com.agyclient.app.i18n.AppI18n.isEnglish) "Failed to open output stream"
                    else "无法打开输出流"
                )
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            return "Download/PocketAntigravity/$safeName"
        }

        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "PocketAntigravity")
        dir.mkdirs()
        val target = File(dir, safeName)
        target.writeBytes(bytes)
        return target.absolutePath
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
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, safeName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooserTitle = if (com.agyclient.app.i18n.AppI18n.isEnglish) {
                "Share / Export Artifact: $safeName"
            } else {
                "分享或导出产物: $safeName"
            }
            Intent.createChooser(send, chooserTitle)
        }
    }
}
