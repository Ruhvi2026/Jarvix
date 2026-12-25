package com.example.jarvix.domain.guardrails

import android.graphics.Rect
import com.example.jarvix.domain.agent.AgentPauseReason
import com.example.jarvix.domain.autonomy.RiskLevel
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardGuardrailEngineTest {

    private fun element(
        text: String? = null,
        desc: String? = null,
        rid: String? = null,
        clickable: Boolean = true
    ) = UiElement(
        text = text,
        contentDescription = desc,
        viewIdResourceName = rid,
        className = "android.widget.Button",
        bounds = Rect(0, 0, 100, 100),
        isClickable = clickable,
        isEditable = false,
        isScrollable = false
    )

    private fun screen(pkg: String, elems: List<UiElement> = emptyList()) = ScreenObservation(
        elements = elems,
        screenWidth = 1080,
        screenHeight = 2400,
        density = 2.0f,
        rotation = 0,
        packageName = pkg
    )

    @Test
    fun packageBlocklist_blocksUpiBankingAndCustomApps() {
        val custom = setOf("com.example.privatevault")
        val engine = HardGuardrailEngine { custom }

        assertTrue(engine.isPackageBlocked("com.google.android.apps.nbu.paisa.user"))
        assertTrue(engine.isPackageBlocked("com.phonepe.app"))
        assertTrue(engine.isPackageBlocked("net.one97.paytm"))
        assertTrue(engine.isPackageBlocked("com.x8bit.bitwarden"))
        assertTrue(engine.isPackageBlocked("com.example.privatevault"))
        assertTrue(engine.isPackageBlocked("com.somebank.mobilebanking"))
        assertFalse(engine.isPackageBlocked("com.google.android.youtube"))
    }

    @Test
    fun evaluateScreen_hardPausesOnBlockedAppAndPaymentDomains() {
        val engine = HardGuardrailEngine()

        val bankVerdict = engine.evaluateScreen(screen("com.phonepe.app"))
        assertTrue(bankVerdict is GuardrailVerdict.HardPause)
        assertEquals(AgentPauseReason.BANKING_BLOCKED, (bankVerdict as GuardrailVerdict.HardPause).reason)

        val razorpayVerdict = engine.evaluateScreen(
            screen("com.android.chrome"),
            browserUrlCandidate = "https://api.razorpay.com/v1/checkout/embedded"
        )
        assertTrue(razorpayVerdict is GuardrailVerdict.HardPause)

        val safeWebVerdict = engine.evaluateScreen(
            screen("com.android.chrome"),
            browserUrlCandidate = "en.wikipedia.org/wiki/Kotlin"
        )
        assertEquals(GuardrailVerdict.Allow, safeWebVerdict)
    }

    @Test
    fun evaluateScreen_handsOverCaptchaAnd2FaScreens() {
        val engine = HardGuardrailEngine()

        val captchaVerdict = engine.evaluateScreen(
            screen("com.android.chrome", listOf(element(text = "Please verify you are human — I'm not a robot")))
        )
        assertTrue(captchaVerdict is GuardrailVerdict.HandoverUser)
        assertEquals("captcha", (captchaVerdict as GuardrailVerdict.HandoverUser).reasonType)

        val twoFaVerdict = engine.evaluateScreen(
            screen("com.android.chrome", listOf(element(text = "Enter verification code from your authenticator")))
        )
        assertTrue(twoFaVerdict is GuardrailVerdict.HandoverUser)
        assertEquals("2fa", (twoFaVerdict as GuardrailVerdict.HandoverUser).reasonType)
    }

    @Test
    fun evaluateAction_blocksAutoPaymentAndAsksConfirmOnSendOrDelete() {
        val engine = HardGuardrailEngine()

        val payVerdict = engine.evaluateAction(
            action = UIAction.Tap(UiTarget(text = "Proceed to Pay ₹499")),
            targetElement = element(text = "Proceed to Pay ₹499")
        )
        assertTrue(payVerdict is GuardrailVerdict.HardPause)
        assertEquals(AgentPauseReason.PAYMENT_CONFIRM, (payVerdict as GuardrailVerdict.HardPause).reason)

        val sendVerdict = engine.evaluateAction(
            action = UIAction.Tap(UiTarget(text = "Send")),
            targetElement = element(text = "Send"),
            strictConfirmation = true
        )
        assertTrue(sendVerdict is GuardrailVerdict.RequireConfirmation)
        assertEquals(RiskLevel.HIGH, (sendVerdict as GuardrailVerdict.RequireConfirmation).riskLevel)

        val launchBank = engine.evaluateAction(UIAction.LaunchTarget("com.sbi.lotusintouch"))
        assertTrue(launchBank is GuardrailVerdict.HardPause)
    }
}
