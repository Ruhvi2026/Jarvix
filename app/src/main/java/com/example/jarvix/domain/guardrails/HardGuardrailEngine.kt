package com.example.jarvix.domain.guardrails

import com.example.jarvix.domain.agent.AgentPauseReason
import com.example.jarvix.domain.autonomy.RiskLevel
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiElement
import java.net.URI
import java.util.Locale

sealed interface GuardrailVerdict {
    data object Allow : GuardrailVerdict
    data class DenyStep(val reason: String) : GuardrailVerdict
    data class HardPause(
        val reason: AgentPauseReason,
        val matchedTarget: String,
        val message: String
    ) : GuardrailVerdict

    data class HandoverUser(
        val reasonType: String,
        val message: String
    ) : GuardrailVerdict

    data class RequireConfirmation(
        val reason: String,
        val riskLevel: RiskLevel
    ) : GuardrailVerdict
}

/**
 * Pure Kotlin, LLM-independent safety boundary enforcing:
 * - Hard blocks on banking, UPI, wallet, and password-manager apps/sites
 * - Mandatory user handover on CAPTCHAs, 2FA, and sensitive credential prompts
 * - Never auto-executing payments/checkouts or unconfirmed irreversible actions
 */
class HardGuardrailEngine(
    private val customBlockedPackagesProvider: () -> Set<String> = { emptySet() }
) {

    fun isPackageBlocked(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val pkg = packageName.lowercase(Locale.ROOT).trim()
        if (pkg in DEFAULT_BLOCKED_PACKAGES) return true
        if (customBlockedPackagesProvider().any { it.equals(pkg, ignoreCase = true) }) return true
        return BLOCKED_PACKAGE_SUBSTRINGS.any { pkg.contains(it) }
    }

    fun extractHostFromUrlBar(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val trimmed = rawUrl.trim().lowercase(Locale.ROOT)
        if (!trimmed.contains('.')) return null
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return try {
            URI(withScheme).host?.removePrefix("www.")
        } catch (_: Exception) {
            trimmed.substringBefore('/').substringBefore('?').removePrefix("www.")
        }
    }

    fun isDomainBlocked(urlOrHost: String?): Boolean {
        val host = extractHostFromUrlBar(urlOrHost) ?: return false
        return BLOCKED_DOMAIN_KEYWORDS.any { kw ->
            host == kw || host.endsWith(".$kw") || host.contains(".$kw.") || host.startsWith("$kw.")
        }
    }

    fun evaluateScreen(
        observation: ScreenObservation,
        browserUrlCandidate: String? = null
    ): GuardrailVerdict {
        val pkg = observation.packageName
        if (isPackageBlocked(pkg)) {
            return GuardrailVerdict.HardPause(
                reason = AgentPauseReason.BANKING_BLOCKED,
                matchedTarget = pkg.orEmpty(),
                message = "Protected banking, UPI, or security app ($pkg) detected. Agent paused automatically."
            )
        }

        if (isDomainBlocked(browserUrlCandidate)) {
            return GuardrailVerdict.HardPause(
                reason = AgentPauseReason.BANKING_BLOCKED,
                matchedTarget = browserUrlCandidate.orEmpty(),
                message = "Protected banking or payment website ($browserUrlCandidate) detected. Agent paused automatically."
            )
        }

        val combinedText = buildString {
            observation.elements.forEach { elem ->
                if (!elem.isVisible) return@forEach
                elem.text?.takeIf { it != "[REDACTED]" }?.let { append(it).append('\n') }
                elem.contentDescription?.takeIf { it != "[REDACTED]" }?.let { append(it).append('\n') }
            }
        }.lowercase(Locale.ROOT)

        if (CAPTCHA_PATTERNS.any { combinedText.contains(it) }) {
            return GuardrailVerdict.HandoverUser(
                reasonType = "captcha",
                message = "CAPTCHA or human verification detected. Please complete it manually, then tap Resume."
            )
        }

        val editableInputs = observation.elements.filter { it.isVisible && (it.isEditable || it.isPassword) }
        val hasPasswordInput = editableInputs.any { it.isPassword }
        val editableText = buildString {
            editableInputs.forEach { elem ->
                elem.text?.takeIf { it != "[REDACTED]" }?.let { append(it).append(' ') }
                elem.contentDescription?.let { append(it).append(' ') }
                elem.viewIdResourceName?.let { append(it).append(' ') }
            }
        }.lowercase(Locale.ROOT)

        // Ignore promotional ads/banners ("10% off HDFC Credit Card", "CVV-free", "Delivery PIN code").
        // Only hard-pause when an actual editable/password credential box is present on screen.
        val hasCredentialInput = editableInputs.isNotEmpty() && (
            CREDENTIAL_HARD_STOP_PATTERNS.any { editableText.contains(it) } ||
                ((hasPasswordInput || editableInputs.any { isNumericPinOrCardInput(it) }) &&
                    CREDENTIAL_HARD_STOP_PATTERNS.any { combinedText.contains(it) })
            )
        if (hasCredentialInput) {
            return GuardrailVerdict.HardPause(
                reason = AgentPauseReason.BANKING_BLOCKED,
                matchedTarget = "sensitive_payment_or_pin_field",
                message = "Sensitive PIN, card, or CVV input field detected. Agent paused for your safety."
            )
        }

        if (TWO_FA_PATTERNS.any { combinedText.contains(it) }) {
            return GuardrailVerdict.HandoverUser(
                reasonType = "2fa",
                message = "Login or two-factor verification detected. Please complete it manually, then tap Resume."
            )
        }

        return GuardrailVerdict.Allow
    }

    fun evaluateAction(
        action: UIAction,
        targetElement: UiElement? = null,
        strictConfirmation: Boolean = true,
        allowPrePaymentReview: Boolean = false,
        blockManualCoupons: Boolean = false,
        screenObservation: ScreenObservation? = null,
        browserUrlCandidate: String? = null
    ): GuardrailVerdict {
        when (action) {
            is UIAction.LaunchTarget -> {
                if (isPackageBlocked(action.packageName)) {
                    return GuardrailVerdict.HardPause(
                        reason = AgentPauseReason.BANKING_BLOCKED,
                        matchedTarget = action.packageName,
                        message = "Blocked opening protected banking/UPI/password app (${action.packageName})."
                    )
                }
            }
            is UIAction.OpenWebUrl -> {
                if (isDomainBlocked(action.url)) {
                    return GuardrailVerdict.HardPause(
                        reason = AgentPauseReason.BANKING_BLOCKED,
                        matchedTarget = action.url,
                        message = "Blocked opening protected banking or payment website (${action.url})."
                    )
                }
            }
            is UIAction.HandoverUser -> {
                return GuardrailVerdict.HandoverUser(action.reasonType, action.message)
            }
            is UIAction.PlaceCall,
            is UIAction.SendSms,
            is UIAction.SendWhatsAppMessage -> {
                return GuardrailVerdict.RequireConfirmation(
                    reason = "Outbound call or message requires your approval.",
                    riskLevel = RiskLevel.HIGH
                )
            }
            else -> Unit
        }

        // Resolve TapNormalized coordinates against the live observation so blind taps cannot bypass checks
        val resolvedTargetElement: UiElement? = targetElement ?: if (action is UIAction.TapNormalized && screenObservation != null) {
            resolveElementAtNormalizedPoint(action.xNorm, action.yNorm, screenObservation)
        } else {
            null
        }

        val targetText = buildString {
            resolvedTargetElement?.text?.takeIf { it != "[REDACTED]" }?.let { append(it).append(' ') }
            resolvedTargetElement?.contentDescription?.takeIf { it != "[REDACTED]" }?.let { append(it).append(' ') }
            resolvedTargetElement?.viewIdResourceName?.let { append(it).append(' ') }
            action.target?.allCandidateLabels()?.forEach { append(it).append(' ') }
        }.lowercase(Locale.ROOT).trim()

        // Fail-closed policy for unlabelled coordinate taps in financial, checkout, or unidentified contexts
        if (action is UIAction.TapNormalized && targetText.isBlank()) {
            val uncertainOrFinancial = isDomainBlocked(browserUrlCandidate) ||
                isPackageBlocked(screenObservation?.packageName) ||
                screenObservation == null ||
                screenObservation.packageName.isNullOrBlank() ||
                hasUncertainFinancialScreenContext(screenObservation)
            if (uncertainOrFinancial) {
                return GuardrailVerdict.HardPause(
                    reason = AgentPauseReason.PAYMENT_CONFIRM,
                    matchedTarget = "unlabelled_tap_xy(${action.xNorm},${action.yNorm})",
                    message = "Cannot safely identify tap target on a sensitive or uncertain screen. Please tap manually."
                )
            }
        }

        if (targetText.isNotBlank()) {
            // Never tap manual coupon / promo / bank-offer buttons during fair base-price comparison
            if (blockManualCoupons && MANUAL_COUPON_OFFER_KEYWORDS.any { containsWordOrPhrase(targetText, it) }) {
                return GuardrailVerdict.DenyStep(
                    "Manual coupon or bank/card offer tap skipped. Keep any auto-applied coupon as-is and read the pre-payment total."
                )
            }

            // Always block actual payment execution / gateway triggers
            if (STRICT_PAY_KEYWORDS.any { containsWordOrPhrase(targetText, it) }) {
                return GuardrailVerdict.HardPause(
                    reason = AgentPauseReason.PAYMENT_CONFIRM,
                    matchedTarget = targetText.take(60),
                    message = "Payment action ('$targetText') blocked from auto-execution. Complete payment manually."
                )
            }

            // Only allow Cart / Checkout / Review navigation when explicitly doing pre-payment comparison
            if (!allowPrePaymentReview && PRE_PAYMENT_REVIEW_KEYWORDS.any { containsWordOrPhrase(targetText, it) }) {
                return GuardrailVerdict.HardPause(
                    reason = AgentPauseReason.PAYMENT_CONFIRM,
                    matchedTarget = targetText.take(60),
                    message = "Checkout action ('$targetText') blocked from auto-execution. Complete payment manually."
                )
            }

            if (strictConfirmation && IRREVERSIBLE_ACTION_KEYWORDS.any { containsWordOrPhrase(targetText, it) }) {
                return GuardrailVerdict.RequireConfirmation(
                    reason = "Confirm sensitive action on '${targetText.take(50)}'?",
                    riskLevel = RiskLevel.HIGH
                )
            }
        }

        return GuardrailVerdict.Allow
    }

    private fun resolveElementAtNormalizedPoint(
        xNorm: Int,
        yNorm: Int,
        obs: ScreenObservation
    ): UiElement? {
        if (obs.screenWidth <= 0 || obs.screenHeight <= 0) return null
        val px = ((xNorm.coerceIn(0, 1000) / 1000f) * obs.screenWidth).toInt()
        val py = ((yNorm.coerceIn(0, 1000) / 1000f) * obs.screenHeight).toInt()
        return obs.elements
            .filter { it.isVisible && !it.bounds.isEmpty && it.bounds.contains(px, py) }
            .minByOrNull { it.bounds.width().toLong() * it.bounds.height().toLong() }
    }

    private fun hasUncertainFinancialScreenContext(obs: ScreenObservation): Boolean {
        val text = buildString {
            obs.elements.forEach { elem ->
                if (!elem.isVisible) return@forEach
                elem.text?.takeIf { it != "[REDACTED]" }?.let { append(it).append(' ') }
                elem.contentDescription?.takeIf { it != "[REDACTED]" }?.let { append(it).append(' ') }
            }
        }.lowercase(Locale.ROOT)
        return STRICT_PAY_KEYWORDS.any { containsWordOrPhrase(text, it) } ||
            PRE_PAYMENT_REVIEW_KEYWORDS.any { containsWordOrPhrase(text, it) } ||
            CREDENTIAL_HARD_STOP_PATTERNS.any { text.contains(it) } ||
            UNCERTAIN_FINANCIAL_MARKERS.any { containsWordOrPhrase(text, it) }
    }

    private fun isNumericPinOrCardInput(elem: UiElement): Boolean {
        val hint = buildString {
            elem.contentDescription?.let { append(it).append(' ') }
            elem.viewIdResourceName?.let { append(it).append(' ') }
        }.lowercase(Locale.ROOT)
        if (hint.contains("pincode") || hint.contains("pin code") || hint.contains("zip")) return false
        return hint.contains("card") || hint.contains("cvv") || hint.contains("cvc") ||
            hint.contains("expiry") || hint.contains("mpin") || hint.contains("upi") ||
            hint.contains("password") || hint.contains("pin")
    }

    private fun containsWordOrPhrase(haystack: String, phrase: String): Boolean {
        val pattern = Regex("(^|[^a-z0-9])${Regex.escape(phrase)}([^a-z0-9]|$)")
        return pattern.containsMatchIn(haystack)
    }

    companion object {
        /**
         * Pure Kotlin redaction helper shared between NodeTreePruner and Accessibility capture
         * so domain code never depends on power-only Android services.
         */
        fun redactSensitiveText(text: String?, isPassword: Boolean, inputType: Int = 0): String? {
            if (text.isNullOrEmpty()) return text
            val isPasswordInputType = (inputType and 0x80) != 0 || // TYPE_TEXT_VARIATION_PASSWORD
                (inputType and 0x90) == 0x90 || // TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                (inputType and 0xE0) == 0xE0 || // TYPE_TEXT_VARIATION_WEB_PASSWORD
                (inputType and 0x12) == 0x12 // TYPE_CLASS_NUMBER | TYPE_NUMBER_VARIATION_PASSWORD
            return if (isPassword || isPasswordInputType) "[REDACTED]" else text
        }

        private val UNCERTAIN_FINANCIAL_MARKERS = listOf(
            "upi",
            "razorpay",
            "payu",
            "billdesk",
            "cvv",
            "debit card",
            "credit card",
            "net banking",
            "netbanking",
            "order summary",
            "total payable",
            "amount payable",
            "select payment"
        )

        val DEFAULT_BLOCKED_PACKAGES: Set<String> = setOf(
            // UPI & Wallets (India + Global)
            "com.google.android.apps.nbu.paisa.user", // Google Pay
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp", // BHIM
            "com.dreamplug.androidapp", // CRED
            "in.amazon.mshop.android.shopping.amazonpay",
            "com.mobikwik_new",
            "com.freecharge.android",
            "com.paypal.android.p2pmobile",
            "com.venmo",
            "com.squareup.cash",
            // Major Indian & Global Banking Apps
            "com.sbi.lotusintouch", // YONO SBI
            "com.sbi.sbifreedomplus",
            "com.snapwork.hdfc", // HDFC Bank
            "com.hdfcbank.payzapp",
            "com.csam.icici.bank.imobile", // iMobile Pay
            "com.axis.mobile",
            "com.msf.kbank.mobile", // Kotak
            "com.infrasofttech.centralbank",
            "com.bankofbaroda.mconnect",
            "com.pnb.mBanking",
            "com.chase.sig.android",
            "com.infonow.bofa",
            "com.wf.wellsfargomobile",
            // Password Managers & Authenticators
            "com.agilebits.onepassword",
            "com.x8bit.bitwarden",
            "keepass2android.keepass2android",
            "com.lastpass.lpandroid",
            "com.dashlane",
            "com.google.android.apps.authenticator2",
            "com.authy.authy"
        )

        private val BLOCKED_PACKAGE_SUBSTRINGS = listOf(
            "netbanking",
            "mobilebanking",
            "banking",
            ".upi",
            "authenticator",
            "keepass",
            "onepassword",
            "bitwarden"
        )

        private val BLOCKED_DOMAIN_KEYWORDS = listOf(
            "razorpay",
            "payu",
            "billdesk",
            "ccavenue",
            "cashfree",
            "stripe",
            "paypal",
            "onlinesbi",
            "hdfcbank",
            "icicibank",
            "axisbank",
            "kotak",
            "netbanking",
            "chase",
            "bankofamerica",
            "wellsfargo"
        )

        private val CAPTCHA_PATTERNS = listOf(
            "i'm not a robot",
            "im not a robot",
            "not a robot",
            "recaptcha",
            "hcaptcha",
            "verify you are human",
            "enter captcha",
            "type the characters",
            "slide to verify",
            "drag the slider",
            "human verification",
            "cloudflare turnstile"
        )

        private val TWO_FA_PATTERNS = listOf(
            "two-factor authentication",
            "2-step verification",
            "enter verification code",
            "enter the otp",
            "one-time password",
            "authenticator app code"
        )

        private val CREDENTIAL_HARD_STOP_PATTERNS = listOf(
            "enter upi pin",
            "upi pin",
            "enter mpin",
            "enter atm pin",
            "cvv",
            "card number",
            "expiry date",
            "credit card number",
            "debit card number",
            "enter credit card",
            "enter debit card",
            "net banking password"
        )

        private val STRICT_PAY_KEYWORDS = listOf(
            "pay",
            "pay now",
            "proceed to pay",
            "place order",
            "confirm order",
            "confirm & pay",
            "complete payment",
            "make payment",
            "pay via upi",
            "transfer money",
            "send money",
            "buy now"
        )

        private val PRE_PAYMENT_REVIEW_KEYWORDS = listOf(
            "checkout",
            "proceed to checkout"
        )

        private val MANUAL_COUPON_OFFER_KEYWORDS = listOf(
            "apply coupon",
            "apply promo",
            "have a coupon",
            "have a promo",
            "apply offer",
            "bank offer",
            "bank offers",
            "card offer",
            "card offers",
            "use coupon"
        )

        private val IRREVERSIBLE_ACTION_KEYWORDS = listOf(
            "send",
            "post",
            "publish",
            "delete",
            "uninstall",
            "remove",
            "erase",
            "clear data",
            "factory reset",
            "submit"
        )
    }
}
