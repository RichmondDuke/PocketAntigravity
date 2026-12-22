package com.agyclient.app.diag

import com.agyclient.app.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

/**
 * Pure-Kotlin helper for Option 1 large-file (>20 MiB) chunked downloads through
 * desktop terminal RPCs (`CreateTerminal` -> `SendTerminalInput` -> `ReadFile` -> `CloseTerminal`).
 */
object TerminalChunkTransfer {
    const val CHUNK_SIZE_BYTES = 4 * 1024 * 1024 // 4 MiB per chunk (well below 20 MiB ReadFile cap)
    const val MAX_CHUNK_BYTES_ALLOWED = 20 * 1024 * 1024
    const val MANIFEST_FILE_NAME = "manifest.json"
    const val PROBE_FILE_NAME = "probe.txt"
    const val TEMP_DIR_PREFIX = "agy_dl_"
    const val MAX_CHUNK_RETRIES = 3
    const val MANIFEST_POLL_INTERVAL_MS = 600L
    const val MANIFEST_WAIT_TIMEOUT_MS = 120_000L

    private val SAFE_CHUNK_NAME = Regex("^[A-Za-z0-9._-]+$")
    private val HEX_SHA256 = Regex("^[0-9a-fA-F]{64}$")
    private val WIN_USER_PREFIX = Regex("^([A-Za-z]:\\\\Users\\\\[^\\\\]+)", RegexOption.IGNORE_CASE)

    enum class ShellKind {
        POWERSHELL,
        CMD,
        POSIX
    }

    data class ChunkEntry(
        val name: String,
        val size: Long
    )

    data class ChunkManifest(
        val totalSize: Long,
        val chunkSize: Int,
        val chunkCount: Int,
        val sha256: String,
        val chunks: List<ChunkEntry>,
        val sourceName: String = ""
    )

    fun detectShellKind(terminalTitle: String, cwd: String, fileUri: String): ShellKind {
        val title = terminalTitle.lowercase()
        if (title.contains("pwsh") || title.contains("powershell")) return ShellKind.POWERSHELL
        if (title.contains("cmd.exe") || title == "cmd" || title.contains("command prompt")) return ShellKind.CMD
        if (title.contains("bash") || title.contains("zsh") || title.contains("fish") ||
            title.contains("wsl") || title.contains("git bash") || Regex("\\bsh\\b").containsMatchIn(title)
        ) {
            return ShellKind.POSIX
        }
        val pathSample = cwd.trim().ifBlank { fileUri.removePrefix("file:///").replace('/', '\\') }
        val looksWindows = (pathSample.length >= 2 && pathSample[0].isLetter() && pathSample[1] == ':') ||
            fileUri.startsWith("file:///", ignoreCase = true) &&
            fileUri.removePrefix("file:///").let { it.length >= 2 && it[0].isLetter() && it[1] == ':' }
        return if (looksWindows) ShellKind.POWERSHELL else ShellKind.POSIX
    }

    fun toShellFilePath(rawPathOrUri: String, shellKind: ShellKind): String {
        var s = rawPathOrUri.trim()
        if (s.startsWith("file://", ignoreCase = true)) {
            s = s.removePrefix("file:///").removePrefix("file://")
            if (s.contains('%')) {
                s = runCatching {
                    URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8.name())
                }.getOrDefault(s)
            }
            if (shellKind != ShellKind.POSIX &&
                s.length >= 3 && s[0] == '/' && s[1].isLetter() && s[2] == ':'
            ) {
                s = s.substring(1)
            } else if (shellKind == ShellKind.POSIX && !s.startsWith("/")) {
                s = "/$s"
            }
        }
        return if (shellKind == ShellKind.POSIX) {
            s.replace('\\', '/')
        } else {
            s.replace('/', '\\')
        }
    }

    fun toDesktopFileUri(path: String): String {
        val trimmed = path.trim()
        if (trimmed.startsWith("file://", ignoreCase = true)) return trimmed
        return if (trimmed.length >= 2 && trimmed[0].isLetter() && trimmed[1] == ':') {
            "file:///${trimmed.replace('\\', '/')}"
        } else {
            "file://${trimmed.replace('\\', '/')}"
        }
    }

    fun joinChildPath(parentDir: String, childName: String, shellKind: ShellKind): String {
        val sep = if (shellKind == ShellKind.POSIX) "/" else "\\"
        return parentDir.trimEnd('/', '\\') + sep + childName.trimStart('/', '\\')
    }

    fun buildTempDirPath(
        sourceFilePath: String,
        cwd: String,
        shellKind: ShellKind,
        token: String
    ): String {
        val safeTok = token.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "tmp" }.take(16)
        val dirName = "$TEMP_DIR_PREFIX$safeTok"
        if (shellKind == ShellKind.POSIX) {
            return "/tmp/$dirName"
        }
        val cwdNorm = cwd.replace('/', '\\')
        val srcNorm = sourceFilePath.replace('/', '\\')
        val userMatch = WIN_USER_PREFIX.find(cwdNorm) ?: WIN_USER_PREFIX.find(srcNorm)
        if (userMatch != null) {
            return "${userMatch.groupValues[1]}\\AppData\\Local\\Temp\\$dirName"
        }
        val parent = srcNorm.substringBeforeLast('\\', "").trimEnd('\\')
        return if (parent.isNotBlank()) "$parent\\.$dirName" else "C:\\Temp\\$dirName"
    }

    fun parseManifestJson(rawJson: String): ChunkManifest {
        val clean = rawJson.removePrefix("\uFEFF").trim()
        if (clean.isEmpty()) throw IOException("Empty chunk manifest")
        val obj = try {
            JSONObject(clean)
        } catch (t: Throwable) {
            throw IOException("Invalid chunk manifest JSON: ${t.message}", t)
        }
        val err = obj.optString("error", "").trim()
        if (err.isNotEmpty()) {
            throw IllegalStateException("Remote chunker error: $err")
        }
        if (!obj.has("totalSize") || !obj.has("chunkSize") || !obj.has("sha256") || !obj.has("chunks")) {
            throw IOException("Chunk manifest missing required fields")
        }
        val totalSize = obj.optLong("totalSize", -1L)
        val chunkSize = obj.optInt("chunkSize", -1)
        val chunkCount = obj.optInt("chunkCount", -1)
        val sha256 = obj.optString("sha256", "").trim().lowercase()
        if (totalSize < 0L) throw IOException("Invalid totalSize: $totalSize")
        if (chunkSize <= 0 || chunkSize > MAX_CHUNK_BYTES_ALLOWED) {
            throw IOException("Invalid chunkSize: $chunkSize")
        }
        if (!HEX_SHA256.matches(sha256)) {
            throw IOException("Invalid sha256 in manifest: $sha256")
        }
        val arr = obj.optJSONArray("chunks") ?: throw IOException("Manifest chunks must be an array")
        val chunks = ArrayList<ChunkEntry>(arr.length())
        var sumBytes = 0L
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: throw IOException("Manifest chunk[$i] is not an object")
            val name = item.optString("name", "").trim()
            val size = item.optLong("size", -1L)
            if (name.isEmpty() || name.contains("..") || !SAFE_CHUNK_NAME.matches(name)) {
                throw IOException("Unsafe chunk name in manifest: $name")
            }
            if (size <= 0L || size > MAX_CHUNK_BYTES_ALLOWED.toLong()) {
                throw IOException("Invalid chunk size for $name: $size")
            }
            chunks.add(ChunkEntry(name = name, size = size))
            sumBytes += size
        }
        if (totalSize > 0L && chunks.isEmpty()) {
            throw IOException("Manifest has non-zero totalSize but zero chunks")
        }
        if (chunkCount >= 0 && chunkCount != chunks.size) {
            throw IOException("Manifest chunkCount ($chunkCount) != chunks.size (${chunks.size})")
        }
        if (sumBytes != totalSize) {
            throw IOException("Manifest chunk sum ($sumBytes) != totalSize ($totalSize)")
        }
        return ChunkManifest(
            totalSize = totalSize,
            chunkSize = chunkSize,
            chunkCount = chunks.size,
            sha256 = sha256,
            chunks = chunks,
            sourceName = obj.optString("sourceName", "")
        )
    }

    fun buildChunkCommand(
        shellKind: ShellKind,
        sourceFilePath: String,
        tempDirPath: String,
        chunkSizeBytes: Int = CHUNK_SIZE_BYTES
    ): String {
        val srcB64 = b64Utf8(sourceFilePath)
        val dirB64 = b64Utf8(tempDirPath)
        return when (shellKind) {
            ShellKind.POWERSHELL -> {
                buildPowerShellChunkScript(srcB64, dirB64, chunkSizeBytes) + "\r\n"
            }
            ShellKind.CMD -> {
                val script = buildPowerShellChunkScript(srcB64, dirB64, chunkSizeBytes)
                "powershell -NoProfile -NonInteractive -EncodedCommand ${b64Utf16Le(script)}\r\n"
            }
            ShellKind.POSIX -> {
                buildPosixChunkCommand(srcB64, dirB64, chunkSizeBytes) + "\n"
            }
        }
    }

    fun buildProbeWriteCommand(
        shellKind: ShellKind,
        tempDirPath: String,
        probeToken: String
    ): String {
        val dirB64 = b64Utf8(tempDirPath)
        val tokB64 = b64Utf8(probeToken)
        return when (shellKind) {
            ShellKind.POWERSHELL -> {
                buildPowerShellProbeScript(dirB64, tokB64) + "\r\n"
            }
            ShellKind.CMD -> {
                val script = buildPowerShellProbeScript(dirB64, tokB64)
                "powershell -NoProfile -NonInteractive -EncodedCommand ${b64Utf16Le(script)}\r\n"
            }
            ShellKind.POSIX -> {
                "d=\$(printf '%s' '$dirB64' | base64 -d); t=\$(printf '%s' '$tokB64' | base64 -d); " +
                    "mkdir -p \"\$d\" && printf '%s' \"\$t\" > \"\$d/$PROBE_FILE_NAME.tmp\" && " +
                    "mv -f \"\$d/$PROBE_FILE_NAME.tmp\" \"\$d/$PROBE_FILE_NAME\"\n"
            }
        }
    }

    fun buildCleanupCommand(
        shellKind: ShellKind,
        tempDirPath: String
    ): String {
        val dirB64 = b64Utf8(tempDirPath)
        return when (shellKind) {
            ShellKind.POWERSHELL -> {
                "& { \$d=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$dirB64')); " +
                    "if (Test-Path -LiteralPath \$d) { Remove-Item -LiteralPath \$d -Recurse -Force -ErrorAction SilentlyContinue } }\r\n"
            }
            ShellKind.CMD -> {
                val script = "\$d=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$dirB64')); " +
                    "if (Test-Path -LiteralPath \$d) { Remove-Item -LiteralPath \$d -Recurse -Force -ErrorAction SilentlyContinue }"
                "powershell -NoProfile -NonInteractive -EncodedCommand ${b64Utf16Le(script)}\r\n"
            }
            ShellKind.POSIX -> {
                "d=\$(printf '%s' '$dirB64' | base64 -d); rm -rf -- \"\$d\"\n"
            }
        }
    }

    private fun buildPowerShellProbeScript(dirB64: String, tokB64: String): String {
        return "& { \$ErrorActionPreference='Stop'; " +
            "\$d=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$dirB64')); " +
            "\$t=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$tokB64')); " +
            "New-Item -ItemType Directory -Force -Path \$d | Out-Null; " +
            "\$pt=Join-Path \$d '$PROBE_FILE_NAME.tmp'; \$pf=Join-Path \$d '$PROBE_FILE_NAME'; " +
            "[IO.File]::WriteAllText(\$pt,\$t,(New-Object Text.UTF8Encoding(\$false))); " +
            "if (Test-Path -LiteralPath \$pf) { Remove-Item -LiteralPath \$pf -Force }; " +
            "Move-Item -LiteralPath \$pt -Destination \$pf -Force }"
    }

    private fun buildPowerShellChunkScript(srcB64: String, dirB64: String, chunkSizeBytes: Int): String {
        return "& { \$ErrorActionPreference='Stop'; " +
            "\$q=[string][char]34; " +
            "\$s=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$srcB64')); " +
            "\$d=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$dirB64')); " +
            "\$cs=$chunkSizeBytes; " +
            "\$mt=Join-Path \$d '$MANIFEST_FILE_NAME.tmp'; \$mf=Join-Path \$d '$MANIFEST_FILE_NAME'; " +
            "New-Item -ItemType Directory -Force -Path \$d | Out-Null; " +
            "try { " +
            "if (-not (Test-Path -LiteralPath \$s -PathType Leaf)) { throw 'Source file not found' }; " +
            "\$fi=New-Object IO.FileInfo(\$s); " +
            "\$buf=New-Object byte[] \$cs; " +
            "\$sha=[Security.Cryptography.SHA256]::Create(); " +
            "\$chunks=New-Object System.Collections.Generic.List[string]; " +
            "\$fs=[IO.File]::Open(\$s,'Open','Read','ReadWrite'); " +
            "\$tot=0L; \$idx=0; " +
            "try { " +
            "while (\$true) { " +
            "\$filled=0; " +
            "while (\$filled -lt \$cs) { \$r=\$fs.Read(\$buf,\$filled,\$cs-\$filled); if (\$r -le 0) { break }; \$filled+=\$r }; " +
            "if (\$filled -le 0) { break }; " +
            "\$sha.TransformBlock(\$buf,0,\$filled,\$null,0) | Out-Null; " +
            "\$nm=('part_{0:D4}' -f \$idx); " +
            "\$pt=Join-Path \$d (\$nm+'.tmp'); \$pf=Join-Path \$d \$nm; " +
            "\$ws=[IO.File]::Create(\$pt); try { \$ws.Write(\$buf,0,\$filled) } finally { \$ws.Close() }; " +
            "if (Test-Path -LiteralPath \$pf) { Remove-Item -LiteralPath \$pf -Force }; " +
            "Move-Item -LiteralPath \$pt -Destination \$pf -Force; " +
            "\$chunks.Add('{'+\$q+'name'+\$q+':'+\$q+\$nm+\$q+','+\$q+'size'+\$q+':'+\$filled+'}'); " +
            "\$tot+=\$filled; \$idx++ " +
            "}; " +
            "\$sha.TransformFinalBlock([byte[]]@(),0,0) | Out-Null " +
            "} finally { \$fs.Close() }; " +
            "\$h=(\$sha.Hash | ForEach-Object { \$_.ToString('x2') }) -join ''; " +
            "\$sha.Dispose(); " +
            "\$sn=\$fi.Name.Replace('\\','\\\\').Replace(\$q,('\\'+\$q)); " +
            "\$j='{'+\$q+'totalSize'+\$q+':'+\$tot+','+\$q+'chunkSize'+\$q+':'+\$cs+','+\$q+'chunkCount'+\$q+':'+\$chunks.Count+','+\$q+'sha256'+\$q+':'+\$q+\$h+\$q+','+\$q+'sourceName'+\$q+':'+\$q+\$sn+\$q+','+\$q+'chunks'+\$q+':['+(\$chunks -join ',')+']}'; " +
            "[IO.File]::WriteAllText(\$mt,\$j,(New-Object Text.UTF8Encoding(\$false))); " +
            "if (Test-Path -LiteralPath \$mf) { Remove-Item -LiteralPath \$mf -Force }; " +
            "Move-Item -LiteralPath \$mt -Destination \$mf -Force; " +
            "Write-Output ('AGY_CHUNK_OK '+\$tot+' '+\$idx+' '+\$h) " +
            "} catch { " +
            "\$msg=\$_.Exception.Message.Replace('\\','\\\\').Replace(\$q,('\\'+\$q)).Replace([string][char]13,' ').Replace([string][char]10,' ').Replace([string][char]9,' '); " +
            "\$ej='{'+\$q+'error'+\$q+':'+\$q+\$msg+\$q+'}'; " +
            "[IO.File]::WriteAllText(\$mt,\$ej,(New-Object Text.UTF8Encoding(\$false))); " +
            "if (Test-Path -LiteralPath \$mf) { Remove-Item -LiteralPath \$mf -Force }; " +
            "Move-Item -LiteralPath \$mt -Destination \$mf -Force; " +
            "Write-Output ('AGY_CHUNK_ERR '+\$msg) " +
            "} }"
    }

    private fun buildPosixChunkCommand(srcB64: String, dirB64: String, chunkSizeBytes: Int): String {
        val py = """
import base64, hashlib, json, os, sys
s = base64.b64decode('$srcB64').decode('utf-8')
d = base64.b64decode('$dirB64').decode('utf-8')
cs = $chunkSizeBytes
os.makedirs(d, exist_ok=True)
mt = os.path.join(d, '$MANIFEST_FILE_NAME.tmp')
mf = os.path.join(d, '$MANIFEST_FILE_NAME')
try:
    h = hashlib.sha256()
    chunks = []
    tot = 0
    idx = 0
    with open(s, 'rb') as f:
        while True:
            buf = f.read(cs)
            if not buf:
                break
            h.update(buf)
            nm = f'part_{idx:04d}'
            pt = os.path.join(d, nm + '.tmp')
            pf = os.path.join(d, nm)
            with open(pt, 'wb') as wf:
                wf.write(buf)
            os.replace(pt, pf)
            chunks.append({'name': nm, 'size': len(buf)})
            tot += len(buf)
            idx += 1
    out = {'totalSize': tot, 'chunkSize': cs, 'chunkCount': len(chunks), 'sha256': h.hexdigest(), 'sourceName': os.path.basename(s), 'chunks': chunks}
    with open(mt, 'w', encoding='utf-8') as wf:
        json.dump(out, wf, separators=(',', ':'))
    os.replace(mt, mf)
    print(f'AGY_CHUNK_OK {tot} {idx} {h.hexdigest()}')
except Exception as e:
    with open(mt, 'w', encoding='utf-8') as wf:
        json.dump({'error': str(e)}, wf, separators=(',', ':'))
    os.replace(mt, mf)
    print(f'AGY_CHUNK_ERR {e}')
""".trimIndent()
        val pyB64 = b64Utf8(py)
        return "python3 -c \"import base64;exec(base64.b64decode('$pyB64').decode('utf-8'))\""
    }

    /**
     * Sequentially fetches each chunk listed in [manifest], retries transient failures per chunk
     * without re-fetching completed chunks, streams bytes directly to [out] without allocating
     * a full-file ByteArray, and verifies exact byte count + SHA-256 before returning.
     */
    suspend fun streamMergeChunksToOutput(
        manifest: ChunkManifest,
        out: OutputStream,
        fetchChunk: suspend (chunk: ChunkEntry, chunkIndex: Int) -> ByteArray,
        onProgress: (writtenBytes: Long, totalBytes: Long, completedChunks: Int, totalChunks: Int) -> Unit = { _, _, _, _ -> },
        maxRetries: Int = MAX_CHUNK_RETRIES,
        retryDelayMs: Long = 500L
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var writtenBytes = 0L
        val totalChunks = manifest.chunks.size
        for ((index, chunk) in manifest.chunks.withIndex()) {
            var attempt = 0
            var chunkBytes: ByteArray? = null
            var lastErr: Throwable? = null
            while (attempt <= maxRetries) {
                try {
                    val data = fetchChunk(chunk, index)
                    if (data.size.toLong() != chunk.size) {
                        throw IOException(
                            "Chunk ${chunk.name} size mismatch: expected=${chunk.size} actual=${data.size}"
                        )
                    }
                    chunkBytes = data
                    break
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    lastErr = t
                    attempt++
                    if (attempt > maxRetries) break
                    if (retryDelayMs > 0L) delay(retryDelayMs * attempt)
                }
            }
            val verified = chunkBytes
                ?: throw IOException(
                    "Failed to download chunk ${chunk.name} after ${maxRetries + 1} attempts: ${lastErr?.message}",
                    lastErr
                )
            out.write(verified)
            digest.update(verified)
            writtenBytes += verified.size.toLong()
            onProgress(writtenBytes, manifest.totalSize, index + 1, totalChunks)
        }
        out.flush()
        if (writtenBytes != manifest.totalSize) {
            throw IOException("Merged size mismatch: expected=${manifest.totalSize} actual=$writtenBytes")
        }
        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actualSha.equals(manifest.sha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch: expected=${manifest.sha256} actual=$actualSha")
        }
        return actualSha
    }

    fun buildAgentSplitPrompt(
        sourceFilePath: String,
        tempDirPath: String,
        chunkSizeBytes: Int = CHUNK_SIZE_BYTES
    ): String {
        val mb = chunkSizeBytes / (1024 * 1024)
        return if (AppI18n.isEnglish) {
            "Please split the local file `$sourceFilePath` into ${mb} MiB binary chunks named `part_0000`, `part_0001`, ... " +
                "inside `$tempDirPath`, compute its SHA-256 hash, and write `$tempDirPath/$MANIFEST_FILE_NAME` as UTF-8 JSON " +
                "with keys `totalSize`, `chunkSize`, `chunkCount`, `sha256`, `sourceName`, and `chunks` ([{\"name\":\"part_0000\",\"size\":...}]). " +
                "Reply with the manifest path once done."
        } else {
            "请把本地文件 `$sourceFilePath` 按每片 ${mb} MiB 切分为 `part_0000`、`part_0001` ... 放到目录 `$tempDirPath`，" +
                "同时计算原文件 SHA-256，并在 `$tempDirPath/$MANIFEST_FILE_NAME` 写入 UTF-8（无 BOM）JSON 清单" +
                "（包含字段 `totalSize`、`chunkSize`、`chunkCount`、`sha256`、`sourceName`、`chunks`: [{\"name\":\"part_0000\",\"size\":...}]）。" +
                "完成后请回复清单路径。"
        }
    }

    private fun b64Utf8(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))

    private fun b64Utf16Le(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_16LE))
}
