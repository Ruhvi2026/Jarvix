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
            observation.elements.take(120).forEach { elem ->
                if (!elem.isVisible) return@forEach
                elem.text?.takeIf { it != "[REDACTED]" }?.let { append(it).append('\n') }
                elem.contentDescription?.let { append(it).append('\n') }
            }
        }.lowercase(Locale.ROOT)

        if (CAPTCHA_PATTERNS.any { combinedText.contains(it) }) {
            return GuardrailVerdict.HandoverUser(
                reasonType = "captcha",
                message = "CAPTCHA or human verification detected. Please complete it manually, then tap Resume."
            )
        }

        if (CREDENTIAL_HARD_STOP_PATTERNS.any { combinedText.contains(it) }) {
            return GuardrailVerdict.HardPause(
                reason = AgentPauseReason.BANKING_BLOCKED,
                matchedTarget = "sensitive_payment_or_pin_field",
                message = "Sensitive PIN, card, or banking field detected. Agent paused for your safety."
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
        strictConfirmation: Boolean = true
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

        val targetText = buildString {
            targetElement?.text?.let { append(it).append(' ') }
            targetElement?.contentDescription?.let { append(it).append(' ') }
            targetElement?.viewIdResourceName?.let { append(it).append(' ') }
            action.target?.allCandidateLabels()?.forEach { append(it).append(' ') }
        }.lowercase(Locale.ROOT).trim()

        if (targetText.isNotBlank()) {
            if (PAYMENT_ACTION_KEYWORDS.any { containsWordOrPhrase(targetText, it) }) {
                return GuardrailVerdict.HardPause(
                    reason = AgentPauseReason.PAYMENT_CONFIRM,
                    matchedTarget = targetText.take(60),
                    message = "Payment or checkout action ('$targetText') blocked from auto-execution. Complete payment manually."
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

    private fun containsWordOrPhrase(haystack: String, phrase: String): Boolean {
        val pattern = Regex("(^|[^a-z0-9])${Regex.escape(phrase)}([^a-z0-9]|$)")
        return pattern.containsMatchIn(haystack)
    }

    companion object {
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
            "debit card",
            "credit card",
            "net banking password"
        )

        private val PAYMENT_ACTION_KEYWORDS = listOf(
            "pay",
            "pay now",
            "proceed to pay",
            "place order",
            "checkout",
            "proceed to checkout",
            "confirm order",
            "complete payment",
            "make payment",
            "transfer money",
            "send money",
            "buy now"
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
