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

    @Test
    fun evaluateScreen_ignoresPromoBannersAndDeliveryPincode_pausesOnEditableCardCvvInput() {
        val engine = HardGuardrailEngine()

        // Non-editable promo banners & delivery pincode should NOT trigger hard pause
        val promoScreen = screen(
            "com.grofers.customerapp",
            listOf(
                element(text = "Get 10% off with HDFC Credit Card", clickable = false),
                element(text = "Save CVV-free instant checkout banner", clickable = false),
                element(text = "Enter Delivery Pincode 700091", clickable = true)
            )
        )
        assertEquals(GuardrailVerdict.Allow, engine.evaluateScreen(promoScreen))

        // Actual editable CVV / card / UPI PIN input MUST trigger BANKING_BLOCKED
        val editableCvv = UiElement(
            text = null,
            contentDescription = "Enter CVV",
            viewIdResourceName = "input_cvv",
            className = "android.widget.EditText",
            bounds = Rect(0, 0, 200, 80),
            isClickable = true,
            isEditable = true,
            isScrollable = false,
            isPassword = true
        )
        val cvvVerdict = engine.evaluateScreen(screen("com.example.shop", listOf(editableCvv)))
        assertTrue(cvvVerdict is GuardrailVerdict.HardPause)
        assertEquals(AgentPauseReason.BANKING_BLOCKED, (cvvVerdict as GuardrailVerdict.HardPause).reason)
    }

    @Test
    fun evaluateAction_twoStagePrePaymentReview_andManualCouponDeny() {
        val engine = HardGuardrailEngine()

        val viewCart = engine.evaluateAction(
            action = UIAction.Tap(UiTarget(text = "View Cart")),
            targetElement = element(text = "View Cart"),
            allowPrePaymentReview = true,
            blockManualCoupons = true
        )
        assertEquals(GuardrailVerdict.Allow, viewCart)

        val checkout = engine.evaluateAction(
            action = UIAction.Tap(UiTarget(text = "Proceed to Checkout")),
            targetElement = element(text = "Proceed to Checkout"),
            allowPrePaymentReview = true,
            blockManualCoupons = true
        )
        assertEquals(GuardrailVerdict.Allow, checkout)

        // Even with allowPrePaymentReview = true, actual payment buttons stay HARD-BLOCKED
        val payNow = engine.evaluateAction(
            action = UIAction.Tap(UiTarget(text = "Place Order")),
            targetElement = element(text = "Place Order"),
            allowPrePaymentReview = true,
            blockManualCoupons = true
        )
        assertTrue(payNow is GuardrailVerdict.HardPause)
        assertEquals(AgentPauseReason.PAYMENT_CONFIRM, (payNow as GuardrailVerdict.HardPause).reason)

        // Manual coupon / bank offer taps are denied softly without halting the loop
        val couponTap = engine.evaluateAction(
            action = UIAction.Tap(UiTarget(text = "Apply Coupon")),
            targetElement = element(text = "Apply Coupon"),
            allowPrePaymentReview = true,
            blockManualCoupons = true
        )
        assertTrue(couponTap is GuardrailVerdict.DenyStep)
    }
}
