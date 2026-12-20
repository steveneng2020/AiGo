package com.aicode.feature.settings.selfdev.skillmarket

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SelfDevSkillMarketFeedback(
    val entryId: String,
    val rating: Int = 0,
    val comment: String = "",
    val updatedAt: Long = 0L
)

internal object SelfDevSkillMarketFeedbackPolicy {
    const val MAX_COMMENT_LENGTH = 200

    fun normalizeRating(value: Int): Int = value.coerceIn(0, 5)

    fun normalizeComment(value: String): String = value.trim().take(MAX_COMMENT_LENGTH)

    fun isValid(rating: Int, comment: String): Boolean =
        normalizeRating(rating) > 0 || normalizeComment(comment).isNotEmpty()

    fun stars(rating: Int): String {
        val normalized = normalizeRating(rating)
        return "★".repeat(normalized) + "☆".repeat(5 - normalized)
    }
}

@Serializable
private data class SelfDevSkillMarketFeedbackFile(
    val items: List<SelfDevSkillMarketFeedback> = emptyList()
)

/** 技能市场本机评分/评论存储；数据只保存在 App 私有目录，不上传。 */
@Singleton
class SelfDevSkillMarketFeedbackStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val file: File get() = File(context.filesDir, "skill_market_feedback.json")

    suspend fun load(): Map<String, SelfDevSkillMarketFeedback> = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked() }
    }

    suspend fun save(entryId: String, rating: Int, comment: String): Map<String, SelfDevSkillMarketFeedback> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val current = readLocked().toMutableMap()
                val normalizedRating = SelfDevSkillMarketFeedbackPolicy.normalizeRating(rating)
                val normalizedComment = SelfDevSkillMarketFeedbackPolicy.normalizeComment(comment)
                if (SelfDevSkillMarketFeedbackPolicy.isValid(normalizedRating, normalizedComment)) {
                    current[entryId] = SelfDevSkillMarketFeedback(
                        entryId = entryId,
                        rating = normalizedRating,
                        comment = normalizedComment,
                        updatedAt = System.currentTimeMillis()
                    )
                } else {
                    current.remove(entryId)
                }
                writeLocked(current)
                current
            }
        }

    suspend fun clear(entryId: String): Map<String, SelfDevSkillMarketFeedback> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readLocked().toMutableMap()
            current.remove(entryId)
            writeLocked(current)
            current
        }
    }

    private fun readLocked(): Map<String, SelfDevSkillMarketFeedback> = runCatching {
        if (!file.isFile) return@runCatching emptyMap()
        json.decodeFromString<SelfDevSkillMarketFeedbackFile>(file.readText())
            .items
            .associateBy { it.entryId }
    }.getOrDefault(emptyMap())

    private fun writeLocked(items: Map<String, SelfDevSkillMarketFeedback>) {
        runCatching {
            file.writeText(
                json.encodeToString(SelfDevSkillMarketFeedbackFile(items.values.sortedBy { it.entryId }))
            )
        }
    }
}

@Composable
internal fun SkillMarketFeedbackEditor(
    entryId: String,
    feedback: SelfDevSkillMarketFeedback?,
    onSave: (Int, String) -> Unit,
    onClear: () -> Unit
) {
    var rating by rememberSaveable(entryId, feedback?.updatedAt) {
        mutableStateOf(feedback?.rating ?: 0)
    }
    var comment by rememberSaveable(entryId, feedback?.updatedAt) {
        mutableStateOf(feedback?.comment.orEmpty())
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = "我的评分与评论（仅保存在本机）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            (1..5).forEach { star ->
                val selected = star <= rating
                Text(
                    text = if (selected) "★" else "☆",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.semanticColors.subtleText,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { rating = if (rating == star) 0 else star }
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            if (feedback != null) {
                Text(
                    text = "已保存",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
            }
        }
        OutlinedTextField(
            value = comment,
            onValueChange = { comment = it.take(SelfDevSkillMarketFeedbackPolicy.MAX_COMMENT_LENGTH) },
            placeholder = { Text("写一句使用评价（最多 200 字）", style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodySmall,
            minLines = 2,
            maxLines = 3,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                enabled = SelfDevSkillMarketFeedbackPolicy.isValid(rating, comment),
                onClick = { onSave(rating, comment) }
            ) {
                Text("保存评分/评论")
            }
            if (feedback != null) {
                Spacer(modifier = Modifier.width(Spacing.xs))
                TextButton(onClick = onClear) { Text("清除") }
            }
        }
    }
}
