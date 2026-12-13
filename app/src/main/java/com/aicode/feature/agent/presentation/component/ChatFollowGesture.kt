package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope

/** 只观察，不消费事件：即使子视图接管了滚动、列表收不到 onPreScroll，按下也要立即停跟随。 */
internal suspend fun PointerInputScope.observeChatFollowGestures(
    isAtBottom: () -> Boolean,
    onPointerDownChanged: (Boolean) -> Unit,
    onFollowChanged: (Boolean) -> Unit,
    onDrag: () -> Unit
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    onPointerDownChanged(true)
    onFollowChanged(false)
    var maxDistance = 0f
    try {
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
            event.changes.forEach { change ->
                maxDistance = maxOf(maxDistance, (change.position - down.position).getDistance())
            }
        } while (event.changes.any { it.pressed })
    } finally {
        onPointerDownChanged(false)
    }
    // 拖动由宿主等惯性稳定后判定；点按则取松手时的位置，而不是恢复按下前的快照。
    if (maxDistance > viewConfiguration.touchSlop) onDrag() else onFollowChanged(isAtBottom())
}
