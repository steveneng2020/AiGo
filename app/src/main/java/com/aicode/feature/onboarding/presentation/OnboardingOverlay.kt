package com.aicode.feature.onboarding.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.aicode.feature.onboarding.domain.OnboardingCoordinator
import com.aicode.feature.onboarding.domain.OnboardingStateHolder
import com.aicode.feature.onboarding.domain.OnboardingStep

/**
 * 新手聚焦引导总覆层（悬浮在页面最顶层）。
 */
@Composable
fun OnboardingOverlay(
    stateHolder: OnboardingStateHolder,
    coordinator: OnboardingCoordinator,
    registry: OnboardingTargetRegistry,
    modifier: Modifier = Modifier,
    onNextStep: ((OnboardingStep) -> Unit)? = null,
    onTargetClick: ((OnboardingStep) -> Unit)? = null
) {
    val state by stateHolder.state.collectAsState()
    if (!state.active) return

    val currentStep = state.step
    val targetRect = registry.targetFor(currentStep)

    SpotlightOverlay(
        currentStep = currentStep,
        targetRect = targetRect,
        onNext = { onNextStep?.invoke(currentStep) ?: coordinator.nextStep(currentStep) },
        onSkip = { coordinator.skip() },
        onTargetClick = onTargetClick?.let { callback -> { callback(currentStep) } },
        modifier = modifier
    )
}
