package com.aicode.feature.agent.presentation.component

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.aicode.R
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.presentation.AIAgentViewModel
import java.io.File
import kotlinx.coroutines.launch

private const val ATTACHMENT_LOG_TAG = "AIChatPanelAttachment"

/** 附件选择、拍照与上传进度；由聊天页入口组合一次，输入框与上传横幅共用。 */
internal class AttachmentUploadState(
    val uploadingCount: State<Int>,
    val pickFiles: () -> Unit,
    val pickImages: () -> Unit,
    val takePhoto: () -> Unit,
    val removePendingAttachment: (Int) -> Unit,
    val pickQueuedFiles: (String, Int) -> Unit = { _, _ -> },
    val pickQueuedImages: (String, Int) -> Unit = { _, _ -> },
    val handlePickedFiles: (List<Uri>) -> Unit = {},
    val handlePickedImages: (List<Uri>) -> Unit = {}
)

/**
 * 附件入口：系统文件选择器、相册多选、拍照，以及选中后的拷贝/上传与结果提示。
 *
 * 上传进度用组合内状态保留：退场动画期间计数已归零，横幅靠调用方的 [rememberLastNonNull] 兜住。
 */
@Composable
internal fun rememberAttachmentUploadState(
    viewModel: AIAgentViewModel,
    projectRoot: String,
    pendingAttachments: List<PendingUploadAttachment>,
    currentSessionId: String?
): AttachmentUploadState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uploadingCount = remember { mutableStateOf(0) }
    var cameraPhotoUri by remember { mutableStateOf<Uri?>(null) }
    // 排队消息的附件目标：非空时本次选择结果追加到该队列项，而不是输入框草稿。
    var queuedAttachmentTargetId by remember { mutableStateOf<String?>(null) }
    var queuedAttachmentTargetCount by remember { androidx.compose.runtime.mutableIntStateOf(0) }

    fun handlePickedAttachments(
        uris: List<Uri>,
        images: Boolean,
        queuedTargetId: String? = null,
        queuedTargetCount: Int? = null
    ) {
        if (uris.isEmpty()) return
        val useDraftCache = viewModel.currentSessionUsesPluginAttachmentWorkflow()
        if (projectRoot.isBlank() && !useDraftCache) {
            Toast.makeText(context, emptyWorkspaceMessage(context), Toast.LENGTH_SHORT).show()
            return
        }
        // 限额基准：排队消息用自己的附件数，输入框草稿用草稿数。
        // 未显式指定队列目标时（剪贴板/+选图/拍照等），默认路由到当前会话队首排队插话，
        // 避免新截图落进输入草稿而排队插话附件不变；队列空则回退草稿。
        val defaultQueued = if (queuedTargetId == null) viewModel.queuedRequests.value.firstOrNull() else null
        val targetId = queuedTargetId ?: defaultQueued?.id
        val baseCount = if (targetId != null) {
            queuedTargetCount ?: defaultQueued?.inputAttachments?.size ?: 0
        } else {
            pendingAttachments.size
        }
        if (!hasAttachmentSlots(baseCount)) {
            Toast.makeText(context, maxAttachmentMessage(context, MAX_PENDING_ATTACHMENTS), Toast.LENGTH_SHORT).show()
            return
        }
        val selected = selectedAttachments(uris, baseCount)
        val targetSessionId = currentSessionId
        scope.launch {
            var successCount = 0
            val failures = mutableListOf<String>()
            uploadingCount.value = selected.size
            try {
                selected.forEach { uri ->
                    runCatching {
                        if (useDraftCache) {
                            copyUriToDraftAttachment(context, uri, includeImageData = images)
                        } else {
                            copyUriToWorkspace(context, uri, viewModel.fileAccess, includeImageData = images)
                                .toPendingAttachment()
                        }
                    }.onSuccess { uploaded ->
                        if (targetId != null) {
                            viewModel.appendQueuedAttachment(targetId, uploaded)
                        } else {
                            viewModel.addAttachmentDraft(uploaded, targetSessionId)
                        }
                        successCount += 1
                    }.onFailure { error ->
                        // URI 路径、查询参数和异常消息都可能包含用户文件名，只记录来源和失败类别。
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                            FileLogger.w(
                                ATTACHMENT_LOG_TAG,
                                "读取选中文件失败 scheme=${uri.scheme} authority=${uri.host} " +
                                    "mime=$mime error=${error.javaClass.name}"
                            )
                        }
                        failures += (error.message ?: uploadFallbackError(context))
                    }
                }
            } finally {
                uploadingCount.value = 0
            }
            // 结果提示：全失败展示首个错误；有文件被上限截断或上传失败时用 partial 文案；全成功用 success 文案。
            val skipped = uris.size - selected.size
            when {
                successCount == 0 && failures.isNotEmpty() ->
                    Toast.makeText(context, failures.first(), Toast.LENGTH_LONG).show()
                skipped > 0 || failures.isNotEmpty() ->
                    Toast.makeText(context, partialUploadMessage(context, successCount), Toast.LENGTH_LONG).show()
                else ->
                    Toast.makeText(context, uploadSuccessMessage(context, successCount), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = queuedAttachmentTargetId
        val targetCount = queuedAttachmentTargetCount
        queuedAttachmentTargetId = null
        queuedAttachmentTargetCount = 0
        handlePickedAttachments(uris, images = false, queuedTargetId = target, queuedTargetCount = targetCount)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        val target = queuedAttachmentTargetId
        val targetCount = queuedAttachmentTargetCount
        queuedAttachmentTargetId = null
        queuedAttachmentTargetCount = 0
        handlePickedAttachments(uris, images = true, queuedTargetId = target, queuedTargetCount = targetCount)
    }

    // 拍照：输出到 cache 临时文件（FileProvider 授权 uri），拍完按图片附件处理。
    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = cameraPhotoUri
        cameraPhotoUri = null
        if (success && uri != null) {
            handlePickedAttachments(listOf(uri), images = true)
        }
    }

    fun takePhoto() {
        val photoFile = File(context.cacheDir, "camera_${System.currentTimeMillis()}.jpg")
        val uri = runCatching {
            androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile
            )
        }.getOrNull()
        if (uri == null) {
            Toast.makeText(context, context.getString(R.string.chat_camera_file_failed), Toast.LENGTH_SHORT).show()
            return
        }
        cameraPhotoUri = uri
        takePictureLauncher.launch(uri)
    }

    return AttachmentUploadState(
        uploadingCount = uploadingCount,
        pickFiles = { filePicker.launch(arrayOf("*/*")) },
        pickImages = {
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        takePhoto = ::takePhoto,
        removePendingAttachment = { index -> viewModel.removeAttachmentDraft(index) },
        pickQueuedFiles = { id, count ->
            queuedAttachmentTargetId = id
            queuedAttachmentTargetCount = count
            filePicker.launch(arrayOf("*/*"))
        },
        pickQueuedImages = { id, count ->
            queuedAttachmentTargetId = id
            queuedAttachmentTargetCount = count
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        handlePickedFiles = { uris -> handlePickedAttachments(uris, images = false) },
        handlePickedImages = { uris -> handlePickedAttachments(uris, images = true) }
    )
}
