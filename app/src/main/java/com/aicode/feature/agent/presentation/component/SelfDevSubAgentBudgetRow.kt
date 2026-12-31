package com.aicode.feature.agent.presentation.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.aicode.core.theme.semanticColors
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevSubAgentBudgetLevel
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevSubAgentBudgetSnapshot
import com.aicode.feature.agent.domain.subagent.selfdev.buildSelfDevSubAgentBudgetUi

@Composable
internal fun SelfDevSubAgentBudgetRow(
    snapshot: SelfDevSubAgentBudgetSnapshot,
    modifier: Modifier = Modifier
) {
    val model = buildSelfDevSubAgentBudgetUi(snapshot) ?: return
    val color = when (model.level) {
        SelfDevSubAgentBudgetLevel.NORMAL -> MaterialTheme.colorScheme.onSurfaceVariant
        SelfDevSubAgentBudgetLevel.NEAR_EXHAUSTED -> MaterialTheme.semanticColors.warning
        SelfDevSubAgentBudgetLevel.EXHAUSTED -> MaterialTheme.colorScheme.error
    }
    Text(
        text = model.summary,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}
