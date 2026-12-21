package com.aicode.feature.agent.presentation.component

import androidx.compose.runtime.Composable

/** 附件弹层：点「+」弹出；选任一来源或点外部都先收起弹层，再回调宿主。 */
@Composable
internal fun ChatInputAttachmentSheet(
    visible: Boolean,
    state: ChatInputState,
    actions: ChatInputActions,
    onDismiss: () -> Unit,
    onPickInstalledApp: () -> Unit = {}
) {
    if (visible) {
        // 运行中同样可上传：附件随队列消息一起提交，用于插队/排队补资料。
        AttachmentSheet(
            canUploadFiles = state.canUploadFiles,
            canUploadImages = state.canUploadImages,
            onUploadFile = {
                onDismiss()
                actions.onUploadFile()
            },
            onUploadImage = {
                onDismiss()
                actions.onUploadImage()
            },
            onTakePhoto = {
                onDismiss()
                actions.onTakePhoto()
            },
            onPickInstalledApp = {
                onDismiss()
                onPickInstalledApp()
            },
            onDismiss = onDismiss
        )
    }
}
