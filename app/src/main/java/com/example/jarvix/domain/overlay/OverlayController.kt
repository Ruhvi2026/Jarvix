package com.example.jarvix.domain.overlay

import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.agent.GuideOverlayHint

/**
 * Flavor-safe contract for rendering floating controls, Guide arrows/highlights,
 * and confirmation/handover prompts over third-party apps.
 * `standard` uses [NoOpOverlayController]; `power` binds to PowerOverlayService.
 */
interface OverlayController {
    fun setOnStopRequested(callback: () -> Unit)
    fun showFloatingPill(status: String, mode: AgentOperationMode, isPaused: Boolean = false)
    fun showGuideHint(hint: GuideOverlayHint)
    fun showActionPrompt(
        title: String,
        message: String,
        primaryLabel: String,
        secondaryLabel: String,
        onPrimary: () -> Unit,
        onSecondary: () -> Unit
    )
    fun clearActionPromptAndGuide()
    fun hideAll()
}

object NoOpOverlayController : OverlayController {
    override fun setOnStopRequested(callback: () -> Unit) = Unit
    override fun showFloatingPill(status: String, mode: AgentOperationMode, isPaused: Boolean) = Unit
    override fun showGuideHint(hint: GuideOverlayHint) = Unit
    override fun showActionPrompt(
        title: String,
        message: String,
        primaryLabel: String,
        secondaryLabel: String,
        onPrimary: () -> Unit,
        onSecondary: () -> Unit
    ) = Unit
    override fun clearActionPromptAndGuide() = Unit
    override fun hideAll() = Unit
}
