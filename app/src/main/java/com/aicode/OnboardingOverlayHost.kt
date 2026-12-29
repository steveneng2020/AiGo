package com.aicode

import android.os.SystemClock
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import com.aicode.feature.agent.presentation.AIAgentViewModel
import com.aicode.feature.onboarding.domain.OnboardingCoordinator
import com.aicode.feature.onboarding.domain.OnboardingStateHolder
import com.aicode.feature.onboarding.domain.OnboardingStep
import com.aicode.feature.onboarding.domain.shouldAcceptOnboardingAdvance
import com.aicode.feature.onboarding.presentation.OnboardingOverlay
import com.aicode.feature.onboarding.presentation.OnboardingTargetRegistry
import com.aicode.feature.settings.presentation.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 首次启动引导覆层（覆盖所有路由之上，全程常驻顶层，页面切换平滑过渡绝不闪烁）。 */
@Composable
internal fun OnboardingOverlayHost(
    stateHolder: OnboardingStateHolder,
    coordinator: OnboardingCoordinator,
    registry: OnboardingTargetRegistry,
    navController: NavHostController,
    settingsViewModel: SettingsViewModel,
    agentViewModel: AIAgentViewModel,
    expanded: Boolean,
    sidebarCollapsed: MutableState<Boolean>,
    drawerState: DrawerState,
    scope: CoroutineScope
) {
    // 引导推进：onNextStep 与 onTargetClick 的语义与实现完全相同，共用同一份 when 避免行为分叉。
    // 事件必须来自当前卡片步骤，且同一手势 450ms 内的重复回调直接丢弃。
    val lastAdvanceAt = remember { mutableLongStateOf(0L) }
    val onboardingAdvance: (OnboardingStep) -> Unit = advance@{ sourceStep ->
        val state = stateHolder.state.value
        val now = SystemClock.elapsedRealtime()
        if (!shouldAcceptOnboardingAdvance(state.step, sourceStep, now, lastAdvanceAt.longValue)) {
            return@advance
        }
        lastAdvanceAt.longValue = now
        val step = state.step
        when (step) {
            OnboardingStep.OPEN_SIDEBAR -> {
                // 大屏侧栏本来就常驻，这里相当于「确保它展开」，不能再往 modal 抽屉里叠一层；
                // 窄窗才真正拉开抽屉。
                if (expanded) sidebarCollapsed.value = false else scope.launch { drawerState.open() }
                coordinator.nextStep(step)
            }
            OnboardingStep.ENTER_SETTINGS -> {
                navController.navigate("settings")
                scope.launch { drawerState.snapTo(DrawerValue.Closed) }
                coordinator.nextStep(step)
            }
            OnboardingStep.CONFIG_PROVIDER -> {
                coordinator.nextStep(step)
            }
            OnboardingStep.PROVIDER_ADD -> {
                coordinator.nextStep(step)
            }
            OnboardingStep.PROVIDER_CONFIG_INFO -> {
                coordinator.nextStep(step)
            }
            OnboardingStep.PROVIDER_FETCH_MODELS -> {
                coordinator.nextStep(step)
            }
            OnboardingStep.SIMULATE_FETCH_DIALOG -> {
                val current = settingsViewModel.providers.value.firstOrNull()
                if (current != null && current.models.isEmpty()) {
                    settingsViewModel.saveProvider(current.copy(models = listOf("deepseek-v4-flash")))
                }
                navController.popBackStack()
                coordinator.nextStep(step)
            }
            OnboardingStep.OPEN_MODEL_PICKER -> {
                coordinator.nextStep(step)
            }
            OnboardingStep.SIMULATE_CHOOSE_MODEL -> {
                val current = settingsViewModel.providers.value.firstOrNull()
                if (current != null && current.models.isNotEmpty()) {
                    agentViewModel.setSessionProviderModel(current.id, current.effectiveModel.ifEmpty { current.models.first() })
                }
                coordinator.nextStep(step)
            }
            OnboardingStep.TERMINAL_INITIALIZATION -> {
                coordinator.nextStep(step)
            }
            OnboardingStep.AUTO_MODE -> {
                coordinator.nextStep(step)
            }
            OnboardingStep.SEND_MESSAGE -> {
                coordinator.complete()
            }
        }
    }
    OnboardingOverlay(
        stateHolder = stateHolder,
        coordinator = coordinator,
        registry = registry,
        onNextStep = onboardingAdvance,
        onTargetClick = onboardingAdvance
    )
}
