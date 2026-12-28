package com.aicode.feature.agent.presentation.component

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.ThemeIcon
import com.aicode.core.ui.AnchorPopup
import com.aicode.core.util.FileLogger
import compose.icons.FeatherIcons
import compose.icons.feathericons.Mic
import java.util.Locale

/**
 * Android 系统语音识别封装：调用设备自带的 RecognitionService，不接云端 ASR、不需要 API Key。
 *
 * 与系统服务交互的回调统一在主线程；每次取消/重开会推进 generation，使旧识别会话迟到的
 * 回调直接丢弃，避免「取消后结果又写回输入框」。
 */
internal class SelfDevVoiceInputManager(private val context: Context) {

    private var recognizer: SpeechRecognizer? = null
    private var generation = 0

    fun isAvailable(): Boolean = recognitionComponent() != null || runCatching {
        SpeechRecognizer.isRecognitionAvailable(context)
    }.getOrDefault(false)

    /**
     * 选定系统识别服务：优先用户设置 `voice_recognition_service`；某些 HyperOS/精简系统
     * 该设置为空，此时即使系统有可用 RecognitionService，默认 API 也会报
     * "no selected voice recognition service"，所以回退到默认解析结果，再不行就优先选启用的系统内置服务。
     */
    private fun recognitionComponent(): ComponentName? {
        val selected = runCatching {
            Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
        }.getOrNull()
        selected?.let { ComponentName.unflattenFromString(it) }?.let { return it }
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val pm = context.packageManager
        val resolved = runCatching {
            pm.resolveService(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull()?.serviceInfo
        if (resolved != null && resolved.enabled) {
            return ComponentName(resolved.packageName, resolved.name)
        }
        val fallback = runCatching { pm.queryIntentServices(intent, 0) }.getOrNull().orEmpty()
            .filter {
                val info = it.serviceInfo
                info != null && info.enabled && info.packageName != context.packageName
            }
            .sortedWith(
                compareByDescending<ResolveInfo> {
                    val flags = it.serviceInfo.applicationInfo?.flags ?: 0
                    flags and ApplicationInfo.FLAG_SYSTEM != 0
                }.thenByDescending { it.priority }
            )
            .firstOrNull()?.serviceInfo ?: return null
        return ComponentName(fallback.packageName, fallback.name)
    }

    fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (SelfDevVoiceError) -> Unit
    ) {
        release()
        val gen = ++generation
        val component = recognitionComponent()
        val engine = if (component != null) {
            runCatching { SpeechRecognizer.createSpeechRecognizer(context, component) }.getOrNull()
        } else {
            runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        }
        if (engine == null) {
            onError(SelfDevVoiceError.UNAVAILABLE)
            return
        }
        recognizer = engine
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (gen != generation) return
                firstResult(partialResults)?.takeIf { it.isNotBlank() }?.let(onPartial)
            }

            override fun onResults(results: Bundle?) {
                if (gen != generation) return
                val text = firstResult(results)?.trim().orEmpty()
                release()
                if (text.isEmpty()) onError(SelfDevVoiceError.NO_SPEECH) else onFinal(text)
            }

            override fun onError(error: Int) {
                if (gen != generation) return
                val mapped = mapError(error)
                FileLogger.w(TAG, "语音识别错误 code=$error mapped=$mapped")
                release()
                onError(mapped)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            Locale.getDefault().toLanguageTag().takeIf { it.isNotBlank() }?.let {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, it)
            }
        }
        runCatching { engine.startListening(intent) }.onFailure {
            if (gen == generation) {
                release()
                onError(SelfDevVoiceError.GENERIC)
            }
        }
    }

    /** 放弃当前识别：结果与错误回调不再送达。 */
    fun cancel() {
        generation++
        destroyRecognizer()
    }

    fun release() {
        generation++
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        val engine = recognizer
        recognizer = null
        runCatching { engine?.destroy() }
    }

    private fun firstResult(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    companion object {
        private const val TAG = "SelfDevVoiceInput"

        fun mapError(code: Int): SelfDevVoiceError = when (code) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SelfDevVoiceError.NO_SPEECH
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER -> SelfDevVoiceError.NETWORK
            SpeechRecognizer.ERROR_AUDIO -> SelfDevVoiceError.AUDIO
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SelfDevVoiceError.ENGINE_PERMISSION
            else -> SelfDevVoiceError.GENERIC
        }
    }
}

/** 输入框右侧麦克风按钮：本机无语音识别服务时不显示；点击开始/结束一次语音输入。 */
@Composable
internal fun SelfDevVoiceInputButton(
    value: String,
    onValueChange: (String) -> Unit
) {
    val context = LocalContext.current
    val manager = remember(context) { SelfDevVoiceInputManager(context.applicationContext) }
    val canHandleRecognizerIntent = remember(context) {
        context.packageManager.resolveActivity(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
            PackageManager.MATCH_DEFAULT_ONLY
        ) != null
    }
    val available = remember(manager, canHandleRecognizerIntent) {
        manager.isAvailable() || canHandleRecognizerIntent
    }
    if (!available) return

    var listening by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    var baseText by remember { mutableStateOf("") }
    var anchor by remember { mutableStateOf(IntRect.Zero) }

    DisposableEffect(manager) {
        onDispose { manager.release() }
    }

    val recognizerActivityLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val recognized = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (result.resultCode == Activity.RESULT_OK && recognized.isNotEmpty()) {
            onValueChange(SelfDevVoiceTextPolicy.join(baseText, recognized))
        }
    }

    fun launchSystemRecognizer() {
        if (!canHandleRecognizerIntent) {
            toast(context, R.string.chat_voice_unavailable)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.chat_voice_listening))
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            Locale.getDefault().toLanguageTag().takeIf { it.isNotBlank() }?.let {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, it)
            }
        }
        runCatching { recognizerActivityLauncher.launch(intent) }
            .onFailure { toast(context, R.string.chat_voice_error_generic) }
    }

    fun begin() {
        baseText = value
        partial = ""
        listening = true
        manager.start(
            onPartial = { text ->
                partial = text
                onValueChange(SelfDevVoiceTextPolicy.join(baseText, text))
            },
            onFinal = { text ->
                onValueChange(SelfDevVoiceTextPolicy.join(baseText, text))
                partial = ""
                listening = false
            },
            onError = { error ->
                partial = ""
                listening = false
                if (error == SelfDevVoiceError.ENGINE_PERMISSION || error == SelfDevVoiceError.UNAVAILABLE) {
                    launchSystemRecognizer()
                } else {
                    toast(context, voiceErrorMessage(error))
                }
            }
        )
    }

    fun finish() {
        manager.cancel()
        partial = ""
        listening = false
    }

    fun cancelListening() {
        if (listening) onValueChange(baseText)
        manager.cancel()
        partial = ""
        listening = false
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            begin()
        } else {
            toast(context, R.string.chat_voice_permission_denied)
        }
    }

    Box {
        IconButton(
            onClick = {
                if (listening) {
                    finish()
                } else if (
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    begin()
                } else {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            modifier = Modifier
                .size(32.dp)
                .onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow()
                    anchor = IntRect(
                        left = bounds.left.toInt(),
                        top = bounds.top.toInt(),
                        right = bounds.right.toInt(),
                        bottom = bounds.bottom.toInt()
                    )
                }
        ) {
            ThemeIcon(
                key = "chat.voice",
                imageVector = FeatherIcons.Mic,
                contentDescription = stringResource(R.string.chat_voice_input),
                tint = if (listening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (listening) {
            AnchorPopup(
                anchor = anchor,
                onDismiss = { cancelListening() },
                fillWidth = false,
                onDoubleTap = null
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ThemeIcon(
                            key = "chat.voice",
                            imageVector = FeatherIcons.Mic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(
                            text = stringResource(R.string.chat_voice_listening),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = partial.ifBlank { stringResource(R.string.chat_voice_listening_hint) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { cancelListening() }) {
                            Text(stringResource(R.string.chat_voice_cancel))
                        }
                        Spacer(Modifier.width(Spacing.xs))
                        Button(onClick = { finish() }) {
                            Text(stringResource(R.string.chat_voice_done))
                        }
                    }
                }
            }
        }
    }
}

private fun toast(context: Context, resId: Int) {
    Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
}

private fun voiceErrorMessage(error: SelfDevVoiceError): Int = when (error) {
    SelfDevVoiceError.UNAVAILABLE -> R.string.chat_voice_unavailable
    SelfDevVoiceError.PERMISSION -> R.string.chat_voice_permission_denied
    SelfDevVoiceError.ENGINE_PERMISSION -> R.string.chat_voice_error_engine_permission
    SelfDevVoiceError.NO_SPEECH -> R.string.chat_voice_error_no_speech
    SelfDevVoiceError.NETWORK -> R.string.chat_voice_error_network
    SelfDevVoiceError.AUDIO,
    SelfDevVoiceError.GENERIC -> R.string.chat_voice_error_generic
}
