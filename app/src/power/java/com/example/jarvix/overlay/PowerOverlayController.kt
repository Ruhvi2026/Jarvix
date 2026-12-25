package com.example.jarvix.overlay

import android.content.Context
import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.agent.GuideOverlayHint
import com.example.jarvix.domain.overlay.OverlayController

/**
 * Power-edition bridge between [OverlayController] and [PowerOverlayService].
 */
class PowerOverlayController(
    private val context: Context
) : OverlayController {

    override fun setOnStopRequested(callback: () -> Unit) {
        PowerOverlayService.onGlobalStopRequested = callback
    }

    override fun showFloatingPill(status: String, mode: AgentOperationMode, isPaused: Boolean) {
        PowerOverlayService.enqueueOrRun(context) { it.showFloatingPill(status, mode, isPaused) }
    }

    override fun showGuideHint(hint: GuideOverlayHint) {
        PowerOverlayService.enqueueOrRun(context) { it.showGuideHint(hint) }
    }

    override fun showActionPrompt(
        title: String,
        message: String,
        primaryLabel: String,
        secondaryLabel: String,
        onPrimary: () -> Unit,
        onSecondary: () -> Unit
    ) {
        PowerOverlayService.enqueueOrRun(context) {
            it.showActionPrompt(title, message, primaryLabel, secondaryLabel, onPrimary, onSecondary)
        }
    }

    override fun clearActionPromptAndGuide() {
        PowerOverlayService.activeService?.clearPromptAndGuide()
    }

    override fun hideAll() {
        PowerOverlayService.stopOverlay(context)
    }
}
