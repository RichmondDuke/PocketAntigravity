package com.agyclient.app.ui.components

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.voice.PcmAudioRecorder
import com.agyclient.app.voice.RemoteAudioTranscriptionClient
import com.agyclient.app.voice.RemoteAudioTranscriptionCodec
import com.agyclient.app.voice.RemoteTranscriptionException
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBg
import com.agyclient.app.ui.theme.AgyBodyText
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyBubble
import com.agyclient.app.ui.theme.AgyCodeBg
import com.agyclient.app.ui.theme.AgyCyan
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySubMuted
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgyText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.sin

object VoiceTextJoiner {
    private fun isSpacelessCjk(ch: Char): Boolean {
        val code = ch.code
        return code in 0x3040..0x30FF ||
            code in 0x3400..0x4DBF ||
            code in 0x4E00..0x9FFF ||
            code in 0xF900..0xFAFF ||
            code in 0xFF00..0xFFEF
    }

    fun join(existing: String, segment: String): String {
        val a = existing.trimEnd()
        val b = segment.trim()
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val last = a.last()
        val first = b.first()
        return if (isSpacelessCjk(last) && isSpacelessCjk(first)) {
            "$a$b"
        } else {
            "$a $b"
        }
    }

    fun normalizeRmsLevel(rmsdB: Float): Float {
        // Android SpeechRecognizer typically emits roughly -2 dB (silence) to ~10 dB (loud speech)
        return ((rmsdB + 2f) / 12f).coerceIn(0.06f, 1f)
    }
}

enum class VoiceDictationPhase {
    IDLE,
    INITIALIZING,
    LISTENING,
    FINALIZING,
    ERROR
}

enum class VoiceLangOption(val labelZh: String, val labelEn: String, val bcp47: String?) {
    AUTO("自动", "Auto", null),
    ZH("中文", "ZH", "zh-CN"),
    EN("EN", "EN", "en-US")
}

data class VoiceAttempt(
    val candidateIndex: Int,
    val preferOffline: Boolean,
    val omitLanguage: Boolean
) {
    fun key(candidateId: String): String = "$candidateId|off=$preferOffline|nolang=$omitLanguage"
}

/**
 * Pure retry planner for headless Android SpeechRecognizer engines.
 * Handles both pre-ready client/busy/language failures (code 5/8/12/13) and
 * post-ready network failures (code 1/2) by trying offline mode and cycling
 * across all installed system RecognitionServices without looping.
 */
object VoiceEnginePlanner {
    fun isNetworkError(errorCode: Int): Boolean {
        return errorCode == SpeechRecognizer.ERROR_NETWORK ||
            errorCode == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
    }

    fun isClientOrLanguageError(errorCode: Int): Boolean {
        return errorCode == SpeechRecognizer.ERROR_CLIENT ||
            errorCode == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
            errorCode == 12 || // ERROR_LANGUAGE_NOT_SUPPORTED (API 31+)
            errorCode == 13    // ERROR_LANGUAGE_UNAVAILABLE (API 31+)
    }

    fun isServicePermissionRejection(errorCode: Int, appHasMicPermission: Boolean): Boolean {
        return errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && appHasMicPermission
    }

    fun nextAttempt(
        current: VoiceAttempt,
        candidateIds: List<String>,
        isOnDeviceCandidate: (Int) -> Boolean,
        errorCode: Int,
        gotReady: Boolean,
        hasTranscript: Boolean,
        hasExplicitLanguage: Boolean,
        appHasMicPermission: Boolean = true,
        triedKeys: Set<String>
    ): VoiceAttempt? {
        if (candidateIds.isEmpty() || hasTranscript) return null

        // When our app already holds RECORD_AUDIO, code=9 means the bound RecognitionService rejected us
        // (common on Xiaomi/HyperOS direct binding to com.xiaomi.mibrain.speech). Skip to the next service.
        if (isServicePermissionRejection(errorCode, appHasMicPermission)) {
            return findNextCandidate(current.candidateIndex, candidateIds, preferOfflineFirst = false, triedKeys = triedKeys)
                ?: findNextCandidate(-1, candidateIds, preferOfflineFirst = false, triedKeys = triedKeys)
        }

        // Network errors happen after onReadyForSpeech: try offline on same engine first, then switch engines.
        if (isNetworkError(errorCode)) {
            if (!current.preferOffline && !isOnDeviceCandidate(current.candidateIndex)) {
                val offlineSame = current.copy(preferOffline = true)
                if (offlineSame.key(candidateIds[offlineSame.candidateIndex]) !in triedKeys) {
                    return offlineSame
                }
            }
            return findNextCandidate(current.candidateIndex, candidateIds, preferOfflineFirst = false, triedKeys = triedKeys)
                ?: findNextCandidate(-1, candidateIds, preferOfflineFirst = true, triedKeys = triedKeys)
        }

        // Client/busy/language errors before listening: try dropping explicit language, then switch engines.
        if (!gotReady && isClientOrLanguageError(errorCode)) {
            if (hasExplicitLanguage && !current.omitLanguage) {
                val noLang = current.copy(omitLanguage = true)
                if (noLang.key(candidateIds[noLang.candidateIndex]) !in triedKeys) {
                    return noLang
                }
            }
            return findNextCandidate(current.candidateIndex, candidateIds, preferOfflineFirst = false, triedKeys = triedKeys)
        }

        return null
    }

    private fun findNextCandidate(
        afterIndex: Int,
        candidateIds: List<String>,
        preferOfflineFirst: Boolean,
        triedKeys: Set<String>
    ): VoiceAttempt? {
        for (idx in (afterIndex + 1) until candidateIds.size) {
            val candidate = VoiceAttempt(
                candidateIndex = idx,
                preferOffline = preferOfflineFirst,
                omitLanguage = false
            )
            if (candidate.key(candidateIds[idx]) !in triedKeys) {
                return candidate
            }
        }
        return null
    }

    fun orderCandidateIds(ids: List<String>, savedPreferredId: String?): List<String> {
        if (ids.isEmpty()) return emptyList()
        fun priority(id: String): Int = when {
            !savedPreferredId.isNullOrBlank() && id == savedPreferredId -> 0
            id == CLOUD_ENGINE_ID -> 1
            id == "default" -> 2
            id == "on-device" -> 4
            id.contains("com.google.", ignoreCase = true) -> 5
            else -> 3 // Vendor/system RecognitionService (Xiaomi, iFlytek, etc.) ahead of Google when Google is unreachable
        }
        return ids.distinct().sortedBy(::priority)
    }

    const val CLOUD_ENGINE_ID = "cloud-official"

    fun friendlyLabel(candidateId: String, isEn: Boolean): String {
        val lower = candidateId.lowercase()
        return when {
            candidateId == CLOUD_ENGINE_ID -> if (isEn) "Cloud ASR" else "官方云端"
            candidateId == "default" -> if (isEn) "System Default" else "系统默认"
            candidateId == "on-device" -> if (isEn) "On-Device" else "本地离线"
            "xiaomi" in lower || "miui" in lower || "mibrain" in lower -> if (isEn) "Xiaomi Voice" else "小米语音"
            "iflytek" in lower -> if (isEn) "iFlytek" else "讯飞语音"
            "google" in lower -> if (isEn) "Google Speech" else "Google 语音"
            "samsung" in lower -> if (isEn) "Samsung Voice" else "三星语音"
            "huawei" in lower || "hivoice" in lower -> if (isEn) "Huawei Voice" else "华为语音"
            else -> candidateId.substringBefore('/').substringAfterLast('.').ifBlank { candidateId }
        }
    }
}

private const val VOICE_PREFS_NAME = "agy_voice_prefs"
private const val PREF_KEY_ENGINE_ID = "verified_engine_id"

private sealed class VoiceServiceCandidate(val id: String) {
    object CloudOfficial : VoiceServiceCandidate(VoiceEnginePlanner.CLOUD_ENGINE_ID)
    object Default : VoiceServiceCandidate("default")
    data class Explicit(val component: ComponentName) : VoiceServiceCandidate(component.flattenToShortString())
    object OnDevice : VoiceServiceCandidate("on-device")
}

private fun resolveVoiceCandidates(
    context: Context,
    cloudAvailable: Boolean
): Pair<List<VoiceServiceCandidate>, String?> {
    val map = LinkedHashMap<String, VoiceServiceCandidate>()
    if (cloudAvailable) {
        map[VoiceServiceCandidate.CloudOfficial.id] = VoiceServiceCandidate.CloudOfficial
    }
    if (runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)) {
        map[VoiceServiceCandidate.Default.id] = VoiceServiceCandidate.Default
    }
    val explicit = runCatching {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentServices(intent, 0)
        }
        services.mapNotNull { ri ->
            val si = ri.serviceInfo ?: return@mapNotNull null
            ComponentName(si.packageName, si.name)
        }.distinct()
    }.getOrDefault(emptyList())
    explicit.forEach { cn ->
        val cand = VoiceServiceCandidate.Explicit(cn)
        map[cand.id] = cand
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val onDeviceOk = runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }.getOrDefault(false)
        if (onDeviceOk) {
            map[VoiceServiceCandidate.OnDevice.id] = VoiceServiceCandidate.OnDevice
        }
    }
    val savedId = runCatching {
        context.getSharedPreferences(VOICE_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_KEY_ENGINE_ID, null)
    }.getOrNull()
    val orderedIds = VoiceEnginePlanner.orderCandidateIds(map.keys.toList(), savedId)
    return orderedIds.mapNotNull { map[it] } to savedId
}

private fun savePreferredEngine(context: Context, engineId: String) {
    runCatching {
        context.getSharedPreferences(VOICE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_KEY_ENGINE_ID, engineId)
            .apply()
    }
}

private fun createRecognizerFor(context: Context, candidate: VoiceServiceCandidate): SpeechRecognizer? {
    return runCatching {
        when (candidate) {
            VoiceServiceCandidate.CloudOfficial -> null
            VoiceServiceCandidate.Default -> SpeechRecognizer.createSpeechRecognizer(context)
            is VoiceServiceCandidate.Explicit -> SpeechRecognizer.createSpeechRecognizer(context, candidate.component)
            VoiceServiceCandidate.OnDevice -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                } else {
                    null
                }
            }
        }
    }.onFailure { err ->
        ConnectionLogStore.warn("VOICE", "createRecognizer failed (${candidate.id}): ${err.message}")
    }.getOrNull()
}

private fun buildRecognitionIntent(
    lang: VoiceLangOption,
    preferOffline: Boolean,
    includeLanguage: Boolean
): Intent {
    return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        if (preferOffline) {
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        if (includeLanguage && lang.bcp47 != null) {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang.bcp47)
        }
    }
}

private fun openVoiceOrAppSettings(context: Context) {
    val voiceIntent = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(voiceIntent) }.isSuccess) return
    val appIntent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(appIntent) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceInputSheet(
    canSendNow: Boolean = true,
    remoteAudioClient: RemoteAudioTranscriptionClient? = null,
    cloudVoiceAvailable: Boolean = false,
    onInsert: (String) -> Unit,
    onSendNow: (String) -> Unit,
    onFallbackSystemRecognizer: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val useCloud = remoteAudioClient != null && cloudVoiceAvailable
    val (candidates, savedVerifiedId) = remember(context, useCloud) {
        resolveVoiceCandidates(context, useCloud)
    }
    var verifiedEngineId by remember(savedVerifiedId) { mutableStateOf(savedVerifiedId) }
    val candidateIds = remember(candidates) { candidates.map { it.id } }

    var phase by remember { mutableStateOf(VoiceDictationPhase.IDLE) }
    var isHolding by remember { mutableStateOf(false) }
    var selectedLang by remember {
        mutableStateOf(if (s.isEn) VoiceLangOption.EN else VoiceLangOption.ZH)
    }
    var committedText by remember { mutableStateOf("") }
    var partialText by remember { mutableStateOf("") }
    var rmsLevel by remember { mutableStateOf(0.08f) }
    var waveTick by remember { mutableStateOf(0) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var statusHint by remember { mutableStateOf<String?>(null) }
    var showSystemFallback by remember { mutableStateOf(false) }
    var showSettingsShortcut by remember { mutableStateOf(false) }
    var sessionTrigger by remember { mutableStateOf(0) }
    var currentAttempt by remember {
        mutableStateOf(VoiceAttempt(candidateIndex = 0, preferOffline = false, omitLanguage = false))
    }

    val recognizerHolder = remember { arrayOfNulls<SpeechRecognizer>(1) }
    val cloudHandleHolder = remember { arrayOfNulls<RemoteAudioTranscriptionClient.StreamSession>(1) }
    val cloudCaptureJobHolder = remember { arrayOfNulls<Job>(1) }
    val cloudRpcJobHolder = remember { arrayOfNulls<Job>(1) }
    val isPcmCapturing = remember { AtomicBoolean(false) }
    val sessionToken = remember { AtomicInteger(0) }
    val gotReadyRef = remember { AtomicBoolean(false) }
    val hasStartedOnceRef = remember { AtomicBoolean(false) }
    val isHoldingRef = remember { AtomicBoolean(false) }
    val pressStartedAtHolder = remember { LongArray(1) }
    val triedKeys = remember { LinkedHashSet<String>() }

    fun destroyCurrentRecognizer() {
        sessionToken.incrementAndGet()
        isPcmCapturing.set(false)
        val cloudHandle = cloudHandleHolder[0]
        cloudHandleHolder[0] = null
        cloudHandle?.cancel()
        cloudCaptureJobHolder[0]?.cancel()
        cloudCaptureJobHolder[0] = null
        cloudRpcJobHolder[0]?.cancel()
        cloudRpcJobHolder[0] = null
        val old = recognizerHolder[0]
        recognizerHolder[0] = null
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    fun finishPendingAndReset(keepError: Boolean = false) {
        destroyCurrentRecognizer()
        if (partialText.isNotBlank()) {
            committedText = VoiceTextJoiner.join(committedText, partialText)
            partialText = ""
        }
        isHolding = false
        isHoldingRef.set(false)
        statusHint = null
        rmsLevel = 0.08f
        if (!keepError) {
            phase = VoiceDictationPhase.IDLE
        }
    }

    fun beginHoldRecording() {
        // Commit any lingering partial from a prior finalizing turn before starting the next hold
        if (partialText.isNotBlank()) {
            committedText = VoiceTextJoiner.join(committedText, partialText)
            partialText = ""
        }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        isHolding = true
        isHoldingRef.set(true)
        pressStartedAtHolder[0] = System.currentTimeMillis()
        errorText = null
        statusHint = null
        showSystemFallback = false
        showSettingsShortcut = false
        triedKeys.clear()
        val idx = currentAttempt.candidateIndex.coerceIn(0, (candidates.size - 1).coerceAtLeast(0))
        val cand = candidates.getOrNull(idx)
        currentAttempt = VoiceAttempt(
            candidateIndex = idx,
            preferOffline = cand is VoiceServiceCandidate.OnDevice,
            omitLanguage = false
        )
        phase = VoiceDictationPhase.INITIALIZING
        sessionTrigger++
    }

    fun endHoldRecording() {
        if (!isHoldingRef.get()) return
        isHolding = false
        isHoldingRef.set(false)
        val heldMs = System.currentTimeMillis() - pressStartedAtHolder[0]
        val activeToken = sessionToken.get()
        val cloudHandle = cloudHandleHolder[0]
        val sr = recognizerHolder[0]
        rmsLevel = 0.08f

        if (cloudHandle != null || isPcmCapturing.get()) {
            isPcmCapturing.set(false)
            if (heldMs < 250L && !gotReadyRef.get()) {
                destroyCurrentRecognizer()
                phase = VoiceDictationPhase.IDLE
                statusHint = if (s.isEn) "Hold longer while speaking" else "按住时间过短，请按住说话"
                return
            }
            phase = VoiceDictationPhase.FINALIZING
            statusHint = null
            cloudHandle?.finishAudio()
            coroutineScope.launch {
                delay(4000L)
                if (sessionToken.get() == activeToken && phase == VoiceDictationPhase.FINALIZING) {
                    finishPendingAndReset()
                }
            }
            return
        }

        if (sr == null) {
            if (heldMs < 250L && !gotReadyRef.get()) {
                phase = VoiceDictationPhase.IDLE
                statusHint = if (s.isEn) "Hold longer while speaking" else "按住时间过短，请按住说话"
            } else {
                phase = VoiceDictationPhase.IDLE
            }
            return
        }

        if (!gotReadyRef.get() && heldMs < 250L) {
            destroyCurrentRecognizer()
            phase = VoiceDictationPhase.IDLE
            statusHint = if (s.isEn) "Hold longer while speaking" else "按住时间过短，请按住说话"
            return
        }

        phase = VoiceDictationPhase.FINALIZING
        statusHint = null
        runCatching { sr.stopListening() }.onFailure {
            finishPendingAndReset()
            return
        }

        // Safety fallback in case an OEM RecognitionService never emits onResults/onError after stopListening()
        coroutineScope.launch {
            delay(2000L)
            if (sessionToken.get() == activeToken && phase == VoiceDictationPhase.FINALIZING) {
                finishPendingAndReset()
            }
        }
    }

    DisposableEffect(Unit) {
        ConnectionLogStore.info(
            "VOICE",
            "candidates=[${candidateIds.joinToString()}]"
        )
        onDispose { destroyCurrentRecognizer() }
    }

    LaunchedEffect(sessionTrigger) {
        if (sessionTrigger == 0) return@LaunchedEffect
        destroyCurrentRecognizer()
        gotReadyRef.set(false)
        errorText = null
        partialText = ""

        if (candidates.isEmpty()) {
            isHolding = false
            isHoldingRef.set(false)
            showSystemFallback = true
            phase = VoiceDictationPhase.ERROR
            errorText = if (s.isEn) {
                "No headless RecognitionService found on this device. You can also use your keyboard voice key."
            } else {
                "当前系统未提供可无界面调用的语音识别服务，可直接使用输入法语音键。"
            }
            return@LaunchedEffect
        }

        if (!isHoldingRef.get()) {
            phase = VoiceDictationPhase.IDLE
            return@LaunchedEffect
        }

        val appHasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!appHasMic) {
            isHolding = false
            isHoldingRef.set(false)
            showSettingsShortcut = true
            showSystemFallback = false
            phase = VoiceDictationPhase.ERROR
            errorText = if (s.isEn) {
                "Microphone permission is denied. Grant it in App Settings."
            } else {
                "未获得麦克风权限，请在应用设置中开启。"
            }
            return@LaunchedEffect
        }

        val idx = currentAttempt.candidateIndex.coerceIn(0, candidates.lastIndex)
        val attempt = if (idx == currentAttempt.candidateIndex) currentAttempt else currentAttempt.copy(candidateIndex = idx)
        val candidate = candidates[idx]
        triedKeys.add(attempt.key(candidate.id))

        if (hasStartedOnceRef.get()) {
            delay(140L)
            if (!isHoldingRef.get()) {
                phase = VoiceDictationPhase.IDLE
                return@LaunchedEffect
            }
        }
        hasStartedOnceRef.set(true)

        val token = sessionToken.incrementAndGet()
        if (candidate is VoiceServiceCandidate.CloudOfficial && remoteAudioClient != null) {
            val preHandleBuf = ArrayDeque<ByteArray>()
            var preHandleBytes = 0
            val handleLock = Any()
            isPcmCapturing.set(true)
            phase = VoiceDictationPhase.INITIALIZING
            statusHint = null

            val rpcJob = coroutineScope.launch {
                try {
                    remoteAudioClient.runSession(
                        languageCode = selectedLang.bcp47,
                        continuous = false,
                        onSessionHandle = { handle ->
                            synchronized(handleLock) {
                                if (token != sessionToken.get()) {
                                    handle.cancel()
                                    return@synchronized
                                }
                                cloudHandleHolder[0] = handle
                                while (preHandleBuf.isNotEmpty()) {
                                    handle.sendAudio(preHandleBuf.removeFirst())
                                }
                                preHandleBytes = 0
                                if (!isPcmCapturing.get()) {
                                    handle.finishAudio()
                                }
                            }
                        },
                        onReady = {
                            withContext(Dispatchers.Main.immediate) {
                                if (token != sessionToken.get()) return@withContext
                                gotReadyRef.set(true)
                                showSystemFallback = false
                                showSettingsShortcut = false
                                errorText = null
                                if (isHoldingRef.get()) {
                                    phase = VoiceDictationPhase.LISTENING
                                }
                            }
                        },
                        onTranscript = { text, isFinal ->
                            withContext(Dispatchers.Main.immediate) {
                                if (token != sessionToken.get()) return@withContext
                                verifiedEngineId = candidate.id
                                savePreferredEngine(context, candidate.id)
                                if (isFinal) {
                                    committedText = VoiceTextJoiner.join(committedText, text)
                                    partialText = ""
                                } else {
                                    partialText = text
                                }
                            }
                        },
                        onComplete = {
                            withContext(Dispatchers.Main.immediate) {
                                if (token != sessionToken.get()) return@withContext
                                finishPendingAndReset()
                            }
                        }
                    )
                } catch (_: CancellationException) {
                    // Cancelled cleanly
                } catch (err: Throwable) {
                    if (token != sessionToken.get()) return@launch
                    val detail = if (err is RemoteTranscriptionException) {
                        "HTTP ${err.httpCode} / ${err.grpcStatus}: ${err.message}"
                    } else {
                        err.message ?: err.javaClass.simpleName
                    }
                    ConnectionLogStore.warn("VOICE", "cloud failed: $detail")
                    val hasPartial = partialText.isNotBlank()
                    if (hasPartial) {
                        finishPendingAndReset()
                        return@launch
                    }
                    val fallbackIdx = candidates.indexOfFirst { cand ->
                        cand !is VoiceServiceCandidate.CloudOfficial && (
                            cand.id == verifiedEngineId ||
                                cand is VoiceServiceCandidate.OnDevice ||
                                cand.id.contains("com.google.", ignoreCase = true)
                            )
                    }
                    if (isHoldingRef.get() && fallbackIdx >= 0) {
                        val fbLabel = VoiceEnginePlanner.friendlyLabel(candidates[fallbackIdx].id, s.isEn)
                        statusHint = if (s.isEn) "Cloud ASR unavailable, trying $fbLabel..." else "云端转写不可用，切换 $fbLabel..."
                        destroyCurrentRecognizer()
                        currentAttempt = VoiceAttempt(
                            candidateIndex = fallbackIdx,
                            preferOffline = candidates[fallbackIdx] is VoiceServiceCandidate.OnDevice,
                            omitLanguage = false
                        )
                        phase = VoiceDictationPhase.INITIALIZING
                        sessionTrigger++
                    } else {
                        finishPendingAndReset(keepError = true)
                        showSystemFallback = true
                        showSettingsShortcut = false
                        phase = VoiceDictationPhase.ERROR
                        errorText = if (s.isEn) {
                            "Cloud ASR failed ($detail). Check VPN or install a local engine."
                        } else {
                            "官方云端转写失败（$detail），请检查代理/账号，或换用本地引擎。"
                        }
                    }
                }
            }
            cloudRpcJobHolder[0] = rpcJob

            val captureJob = coroutineScope.launch(Dispatchers.IO) {
                val capErr = PcmAudioRecorder.captureLoop(
                    isRunning = { isPcmCapturing.get() && token == sessionToken.get() },
                    onRmsLevel = { level ->
                        launch(Dispatchers.Main) {
                            if (token == sessionToken.get() && isHoldingRef.get()) {
                                rmsLevel = level
                                waveTick = (waveTick + 1) and 0x7FFF
                            }
                        }
                    },
                    onPcmChunk = { pcm ->
                        synchronized(handleLock) {
                            val h = cloudHandleHolder[0]
                            if (h != null) {
                                h.sendAudio(pcm)
                            } else {
                                while (preHandleBytes + pcm.size > RemoteAudioTranscriptionCodec.PRE_READY_MAX_BYTES &&
                                    preHandleBuf.isNotEmpty()
                                ) {
                                    preHandleBytes -= preHandleBuf.removeFirst().size
                                }
                                preHandleBuf.addLast(pcm)
                                preHandleBytes += pcm.size
                            }
                        }
                    }
                )
                if (capErr != null) {
                    withContext(Dispatchers.Main.immediate) {
                        if (token != sessionToken.get()) return@withContext
                        ConnectionLogStore.warn("VOICE", "AudioRecord error: $capErr")
                        finishPendingAndReset(keepError = true)
                        showSystemFallback = true
                        phase = VoiceDictationPhase.ERROR
                        errorText = if (s.isEn) "Mic capture failed: $capErr" else "麦克风采集失败：$capErr"
                    }
                }
            }
            cloudCaptureJobHolder[0] = captureJob
            return@LaunchedEffect
        }

        val sr = createRecognizerFor(context, candidate)
        if (sr == null) {
            val next = if (isHoldingRef.get()) {
                VoiceEnginePlanner.nextAttempt(
                    current = attempt,
                    candidateIds = candidateIds,
                    isOnDeviceCandidate = { candidates.getOrNull(it) is VoiceServiceCandidate.OnDevice },
                    errorCode = SpeechRecognizer.ERROR_CLIENT,
                    gotReady = false,
                    hasTranscript = false,
                    hasExplicitLanguage = selectedLang.bcp47 != null,
                    appHasMicPermission = appHasMic,
                    triedKeys = triedKeys
                )
            } else null
            if (next != null) {
                destroyCurrentRecognizer()
                currentAttempt = next
                sessionTrigger++
            } else {
                isHolding = false
                isHoldingRef.set(false)
                showSystemFallback = true
                phase = VoiceDictationPhase.ERROR
                errorText = s.voiceUnavailable
            }
            return@LaunchedEffect
        }

        recognizerHolder[0] = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (token != sessionToken.get()) return
                gotReadyRef.set(true)
                showSystemFallback = false
                statusHint = null
                if (isHoldingRef.get()) {
                    phase = VoiceDictationPhase.LISTENING
                }
                errorText = null
                ConnectionLogStore.info(
                    "VOICE",
                    "ready (${candidate.id}, offline=${attempt.preferOffline}, lang=${if (attempt.omitLanguage) "omit" else selectedLang.bcp47 ?: "auto"})"
                )
            }

            override fun onBeginningOfSpeech() {
                if (token != sessionToken.get()) return
                if (isHoldingRef.get()) {
                    phase = VoiceDictationPhase.LISTENING
                }
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (token != sessionToken.get()) return
                if (isHoldingRef.get()) {
                    rmsLevel = VoiceTextJoiner.normalizeRmsLevel(rmsdB)
                    waveTick = (waveTick + 1) and 0x7FFF
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (token != sessionToken.get()) return
                rmsLevel = 0.08f
                if (phase == VoiceDictationPhase.LISTENING) {
                    phase = VoiceDictationPhase.FINALIZING
                }
            }

            override fun onError(error: Int) {
                if (token != sessionToken.get()) return
                rmsLevel = 0.08f
                val hasCurrentPartial = partialText.isNotBlank()
                val hasAnyTranscript = committedText.isNotBlank() || hasCurrentPartial
                ConnectionLogStore.warn(
                    "VOICE",
                    "error=$error (${candidate.id}, offline=${attempt.preferOffline}, ready=${gotReadyRef.get()}, holding=${isHoldingRef.get()}, omitLang=${attempt.omitLanguage})"
                )

                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    finishPendingAndReset()
                    if (!hasAnyTranscript) {
                        statusHint = if (s.isEn) "Didn't catch any speech. Hold to try again." else "未识别到语音，按住重试。"
                    }
                    return
                }

                val appHasMicNow = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED

                // Auto-fallback only while the user is still holding (never silently reopen mic after release)
                val next = if (isHoldingRef.get() && !hasCurrentPartial) {
                    VoiceEnginePlanner.nextAttempt(
                        current = attempt,
                        candidateIds = candidateIds,
                        isOnDeviceCandidate = { candidates.getOrNull(it) is VoiceServiceCandidate.OnDevice },
                        errorCode = error,
                        gotReady = gotReadyRef.get(),
                        hasTranscript = false,
                        hasExplicitLanguage = selectedLang.bcp47 != null,
                        appHasMicPermission = appHasMicNow,
                        triedKeys = triedKeys
                    )
                } else null
                if (next != null) {
                    val nextLabel = VoiceEnginePlanner.friendlyLabel(candidates[next.candidateIndex].id, s.isEn)
                    statusHint = when {
                        VoiceEnginePlanner.isServicePermissionRejection(error, appHasMicNow) ->
                            if (s.isEn) "Engine rejected call, trying $nextLabel..." else "当前引擎拒绝调用，切换 $nextLabel..."
                        next.preferOffline ->
                            if (s.isEn) "Switching to offline ($nextLabel)..." else "网络异常，自动切换离线模式 ($nextLabel)..."
                        else ->
                            if (s.isEn) "Switching engine to $nextLabel..." else "自动切换语音引擎: $nextLabel..."
                    }
                    // Immediately invalidate & destroy old recognizer so duplicate synchronous onError calls are ignored
                    destroyCurrentRecognizer()
                    phase = VoiceDictationPhase.INITIALIZING
                    currentAttempt = next
                    sessionTrigger++
                    return
                }

                // Keep partial speech if the user already spoke something before an error on release
                if (hasCurrentPartial) {
                    finishPendingAndReset()
                    return
                }

                finishPendingAndReset(keepError = true)
                showSystemFallback = true
                showSettingsShortcut = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                    VoiceEnginePlanner.isNetworkError(error)
                phase = VoiceDictationPhase.ERROR
                val triedNames = candidates.map { VoiceEnginePlanner.friendlyLabel(it.id, s.isEn) }.joinToString(" / ")
                val currentLabel = VoiceEnginePlanner.friendlyLabel(candidate.id, s.isEn)
                errorText = when {
                    error == SpeechRecognizer.ERROR_AUDIO ->
                        if (s.isEn) "Microphone recording error." else "麦克风录音异常。"
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && appHasMicNow ->
                        if (s.isEn) {
                            "Engine [$currentLabel] refused access (code=9). Check its mic permission in Voice Settings or try System Popup."
                        } else {
                            "引擎「$currentLabel」拒绝调用或自身无麦克风权限（code=9），可检查语音设置或点系统弹窗。"
                        }
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        if (s.isEn) "Microphone permission is required." else "需要麦克风权限才能语音输入。"
                    VoiceEnginePlanner.isNetworkError(error) ->
                        if (s.isEn) {
                            "Network error across [$triedNames] (online+offline, code=$error). Check VPN/offline pack."
                        } else {
                            "已尝试 [$triedNames]（含离线）仍网络异常（code=$error），请检查代理或离线包。"
                        }
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        if (s.isEn) "Speech engine is busy, please hold again." else "语音引擎正忙，请重新按住重试。"
                    error == SpeechRecognizer.ERROR_CLIENT ->
                        if (s.isEn) {
                            "Service rejected request (code=5). Tried [$triedNames]."
                        } else {
                            "识别服务调用失败（code=5），已尝试 [$triedNames]。"
                        }
                    else ->
                        if (s.isEn) "Speech recognition failed (code=$error)." else "语音识别失败（code=$error）。"
                }
            }

            override fun onResults(results: Bundle?) {
                if (token != sessionToken.get()) return
                rmsLevel = 0.08f
                statusHint = null
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (best.isNotEmpty()) {
                    verifiedEngineId = candidate.id
                    savePreferredEngine(context, candidate.id)
                    committedText = VoiceTextJoiner.join(committedText, best)
                } else if (partialText.isNotBlank()) {
                    verifiedEngineId = candidate.id
                    savePreferredEngine(context, candidate.id)
                    committedText = VoiceTextJoiner.join(committedText, partialText)
                }
                partialText = ""
                isHolding = false
                isHoldingRef.set(false)
                phase = VoiceDictationPhase.IDLE
                destroyCurrentRecognizer()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (token != sessionToken.get()) return
                val live = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (live.isNotEmpty()) {
                    verifiedEngineId = candidate.id
                    savePreferredEngine(context, candidate.id)
                    partialText = live
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = buildRecognitionIntent(
            lang = selectedLang,
            preferOffline = attempt.preferOffline || candidate is VoiceServiceCandidate.OnDevice,
            includeLanguage = !attempt.omitLanguage
        )
        phase = VoiceDictationPhase.INITIALIZING
        ConnectionLogStore.info(
            "VOICE",
            "start (${candidate.id}, offline=${attempt.preferOffline}, lang=${if (attempt.omitLanguage) "omit" else selectedLang.bcp47 ?: "auto"})"
        )
        runCatching {
            sr.startListening(intent)
        }.onFailure { err ->
            ConnectionLogStore.warn("VOICE", "startListening threw (${candidate.id}): ${err.message}")
            val next = if (isHoldingRef.get()) {
                VoiceEnginePlanner.nextAttempt(
                    current = attempt,
                    candidateIds = candidateIds,
                    isOnDeviceCandidate = { candidates.getOrNull(it) is VoiceServiceCandidate.OnDevice },
                    errorCode = SpeechRecognizer.ERROR_CLIENT,
                    gotReady = false,
                    hasTranscript = false,
                    hasExplicitLanguage = selectedLang.bcp47 != null,
                    appHasMicPermission = appHasMic,
                    triedKeys = triedKeys
                )
            } else null
            if (next != null) {
                destroyCurrentRecognizer()
                currentAttempt = next
                sessionTrigger++
            } else {
                finishPendingAndReset(keepError = true)
                showSystemFallback = true
                phase = VoiceDictationPhase.ERROR
                errorText = err.message ?: s.voiceUnavailable
            }
        }
    }

    val fullText = remember(committedText, partialText) {
        VoiceTextJoiner.join(committedText, partialText)
    }
    val isRecordingActive = isHolding || phase == VoiceDictationPhase.LISTENING || phase == VoiceDictationPhase.INITIALIZING
    val haloScale by animateFloatAsState(
        targetValue = if (isHolding && phase == VoiceDictationPhase.LISTENING) 1f + rmsLevel * 0.48f
        else if (isHolding) 1.15f
        else 1f,
        animationSpec = tween(durationMillis = 120)
    )
    val buttonScale by animateFloatAsState(
        targetValue = if (isHolding) 0.94f else 1f,
        animationSpec = tween(durationMillis = 90)
    )
    val statusDotColor = when (phase) {
        VoiceDictationPhase.LISTENING -> AgyGreen
        VoiceDictationPhase.INITIALIZING, VoiceDictationPhase.FINALIZING -> AgyAmber
        VoiceDictationPhase.ERROR -> AgyRed
        VoiceDictationPhase.IDLE -> AgyPrimary
    }
    val statusLabel = when {
        !statusHint.isNullOrBlank() -> statusHint!!
        phase == VoiceDictationPhase.INITIALIZING -> if (s.isEn) "Starting microphone..." else "正在启动麦克风..."
        phase == VoiceDictationPhase.LISTENING -> if (s.isEn) "Recording · Release to stop" else "正在录音 · 松开停止"
        phase == VoiceDictationPhase.FINALIZING -> if (s.isEn) "Transcribing..." else "正在识别转写..."
        phase == VoiceDictationPhase.ERROR -> if (s.isEn) "Hold mic to retry" else "识别失败，可重新按住"
        fullText.isNotBlank() -> if (s.isEn) "Hold mic to continue" else "可按住继续录音"
        else -> if (s.isEn) "Ready · Hold to talk" else "按住麦克风开始录音"
    }

    ModalBottomSheet(
        onDismissRequest = {
            destroyCurrentRecognizer()
            onDismiss()
        },
        containerColor = AgySurfaceObsidian
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                    Text(
                        text = statusLabel,
                        color = AgyText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    VoiceLangOption.values().forEach { opt ->
                        val active = selectedLang == opt
                        Text(
                            text = if (s.isEn) opt.labelEn else opt.labelZh,
                            color = if (active) AgyBg else AgyMuted,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) AgyPrimary else AgyBubble)
                                .clickable {
                                    triedKeys.clear()
                                    currentAttempt = VoiceAttempt(
                                        candidateIndex = currentAttempt.candidateIndex.coerceIn(0, (candidates.size - 1).coerceAtLeast(0)),
                                        preferOffline = currentAttempt.preferOffline,
                                        omitLanguage = false
                                    )
                                    selectedLang = opt
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            destroyCurrentRecognizer()
                            onDismiss()
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = s.close, tint = AgyMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Fixed-height engine selector row (never saves untested choice; only real results persist preference)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                candidates.forEachIndexed { idx, cand ->
                    val active = idx == currentAttempt.candidateIndex
                    val modeTag = if (active && currentAttempt.preferOffline && cand !is VoiceServiceCandidate.OnDevice) {
                        if (s.isEn) " · Offline" else " · 离线"
                    } else ""
                    Text(
                        text = VoiceEnginePlanner.friendlyLabel(cand.id, s.isEn) + modeTag,
                        color = if (active) AgyCyan else AgyMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) AgyCyan.copy(alpha = 0.14f) else AgyBubble)
                            .border(
                                1.dp,
                                if (active) AgyCyan.copy(alpha = 0.5f) else AgyBorder,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                triedKeys.clear()
                                errorText = null
                                statusHint = null
                                showSettingsShortcut = false
                                showSystemFallback = false
                                currentAttempt = VoiceAttempt(
                                    candidateIndex = idx,
                                    preferOffline = cand is VoiceServiceCandidate.OnDevice,
                                    omitLanguage = false
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Live RMS amplitude waveform visualizer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AgyCodeBg)
                    .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
            ) {
                val barCount = 20
                for (i in 0 until barCount) {
                    val centerDist = abs(i - (barCount - 1) / 2f) / ((barCount - 1) / 2f)
                    val envelope = 1f - centerDist * 0.62f
                    val wave = if (isHolding && (phase == VoiceDictationPhase.LISTENING || phase == VoiceDictationPhase.INITIALIZING)) {
                        val sVal = abs(sin((waveTick * 0.45f) + i * 0.68f))
                        (0.14f + rmsLevel * 0.86f * envelope * (0.45f + 0.55f * sVal)).coerceIn(0.12f, 1f)
                    } else {
                        (0.12f + 0.08f * envelope).coerceIn(0.12f, 0.28f)
                    }
                    val targetHeight by animateFloatAsState(
                        targetValue = wave,
                        animationSpec = tween(durationMillis = 90)
                    )
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height((32f * targetHeight).dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                when {
                                    phase == VoiceDictationPhase.LISTENING -> if (i % 2 == 0) AgyPrimary else AgyCyan
                                    isHolding && phase == VoiceDictationPhase.INITIALIZING -> if (i % 2 == 0) AgyAmber else AgyPrimary
                                    phase == VoiceDictationPhase.ERROR -> AgyRed.copy(alpha = 0.45f)
                                    else -> AgyMuted.copy(alpha = 0.45f)
                                }
                            )
                    )
                }
            }

            // Fixed-height streaming transcript well (prevents mic button from shifting vertically)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AgyCodeBg)
                    .border(
                        1.dp,
                        if (phase == VoiceDictationPhase.LISTENING) AgyPrimary.copy(alpha = 0.45f) else AgyBorder,
                        RoundedCornerShape(12.dp)
                    )
                    .padding(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    if (fullText.isBlank()) {
                        Text(
                            text = if (s.isEn) "Hold the mic button to speak..." else "按住下方麦克风开始说话，松开停止，可反复按住追加...",
                            color = AgySubMuted,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp
                        )
                    } else {
                        SelectionContainer {
                            Text(
                                text = fullText,
                                color = AgyText,
                                fontSize = 14.5.sp,
                                lineHeight = 22.sp
                            )
                        }
                    }
                }
                if (fullText.isNotBlank()) {
                    Text(
                        text = s.clear,
                        color = AgyMuted,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .clip(RoundedCornerShape(6.dp))
                            .background(AgySurfaceObsidian.copy(alpha = 0.9f))
                            .clickable {
                                committedText = ""
                                partialText = ""
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Fixed-height feedback slot so error text / action buttons NEVER move the Mic button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (!errorText.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = errorText!!,
                            color = AgyRed,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (showSettingsShortcut) {
                            TextButton(
                                onClick = { openVoiceOrAppSettings(context) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (s.isEn) "Settings" else "设置",
                                    color = AgyAmber,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        if (showSystemFallback) {
                            TextButton(
                                onClick = {
                                    destroyCurrentRecognizer()
                                    onDismiss()
                                    onFallbackSystemRecognizer()
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (s.isEn) "System" else "系统弹窗",
                                    color = AgyPrimary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }

            // Center Hold-to-Talk Mic control pinned in fixed-height container (zero vertical jump)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(114.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier.size(90.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .scale(haloScale)
                            .clip(CircleShape)
                            .background(
                                if (isRecordingActive) AgyRed.copy(alpha = 0.18f)
                                else AgyPrimary.copy(alpha = 0.14f)
                            )
                    )
                    Box(
                        modifier = Modifier
                            .size(62.dp)
                            .scale(buttonScale)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isRecordingActive -> AgyRed
                                    phase == VoiceDictationPhase.FINALIZING -> AgyAmber
                                    else -> AgyPrimary
                                }
                            )
                            .pointerInput(candidates, selectedLang) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    beginHoldRecording()
                                    try {
                                        waitForUpOrCancellation()
                                    } finally {
                                        endHoldRecording()
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isRecordingActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = s.voiceInputLabel,
                            tint = AgyBg,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Text(
                    text = when {
                        isHolding -> if (s.isEn) "Release to stop" else "松开停止"
                        phase == VoiceDictationPhase.FINALIZING -> if (s.isEn) "Transcribing..." else "正在转写..."
                        fullText.isNotBlank() -> if (s.isEn) "Hold to keep talking" else "按住继续录音"
                        else -> if (s.isEn) "Hold to talk" else "按住说话"
                    },
                    color = if (isHolding) AgyRed else AgyMuted,
                    fontSize = 11.5.sp,
                    fontWeight = if (isHolding) FontWeight.SemiBold else FontWeight.Normal
                )
            }

            // Bottom action buttons (fixed height)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        destroyCurrentRecognizer()
                        onDismiss()
                    },
                    modifier = Modifier.weight(0.28f)
                ) {
                    Text(s.cancel, color = AgyMuted, fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = {
                        if (fullText.isNotBlank()) {
                            destroyCurrentRecognizer()
                            onInsert(fullText)
                            onDismiss()
                        }
                    },
                    enabled = fullText.isNotBlank(),
                    modifier = Modifier.weight(0.36f)
                ) {
                    Text(
                        text = if (s.isEn) "Insert" else "填入草稿",
                        color = if (fullText.isNotBlank()) AgyBodyText else AgySubMuted,
                        fontSize = 12.5.sp
                    )
                }
                Button(
                    onClick = {
                        if (canSendNow && fullText.isNotBlank()) {
                            destroyCurrentRecognizer()
                            onSendNow(fullText)
                            onDismiss()
                        }
                    },
                    enabled = canSendNow && fullText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AgyGreen, contentColor = AgyBg),
                    modifier = Modifier.weight(0.36f)
                ) {
                    Text(
                        text = if (s.isEn) "Send" else "直接发送",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
