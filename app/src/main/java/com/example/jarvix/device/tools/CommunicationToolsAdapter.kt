package com.example.jarvix.device.tools

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.example.jarvix.device.app.AppResolver
import com.example.jarvix.device.app.PackageManagerAppResolver
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import java.net.URLEncoder
import java.util.Locale

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String,
    val typeLabel: String = "Mobile",
    val contactId: String? = null
)

/**
 * Native Android communication tools:
 * - Fuzzy contact resolution (READ_CONTACTS)
 * - Phone calling with SIM hint support ("jio", "airtel", "sim 1", "sim 2") & CALL_PHONE / ACTION_DIAL fallback
 * - SMS sending (SEND_SMS or ACTION_SENDTO draft fallback)
 * - WhatsApp / WhatsApp Business messaging deep link
 */
class CommunicationToolsAdapter(private val context: Context) {

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun hasCallPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    fun hasSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun resolveContacts(query: String): List<ContactMatch> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (PHONE_REGEX.matches(trimmed)) {
            return listOf(ContactMatch(trimmed, trimmed.replace(Regex("[\\s\\-()]"), ""), "Number"))
        }
        if (!hasContactsPermission()) return emptyList()

        val lowerQuery = trimmed.lowercase(Locale.ROOT)
        val scored = mutableListOf<Pair<Double, ContactMatch>>()
        val seenDigits = mutableSetOf<String>()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL
        )
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)
                while (cursor.moveToNext()) {
                    val contactId = if (idIdx >= 0) cursor.getString(idIdx) else null
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val number = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isEmpty() || number.isEmpty()) continue
                    val normDigits = number.filter { it.isDigit() }.let { if (it.length > 10) it.takeLast(10) else it }
                    val dedupKey = "${name.lowercase(Locale.ROOT)}_$normDigits"
                    if (!seenDigits.add(dedupKey)) continue

                    val lowerName = name.lowercase(Locale.ROOT)
                    val score = when {
                        lowerName == lowerQuery -> 1.0
                        lowerName.contains(lowerQuery) -> 0.90
                        else -> PackageManagerAppResolver.normalizedSimilarity(lowerQuery, lowerName)
                    }
                    if (score >= 0.62) {
                        val typeVal = if (typeIdx >= 0) cursor.getInt(typeIdx) else ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        val customLabel = if (labelIdx >= 0) cursor.getString(labelIdx) else null
                        val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                            context.resources, typeVal, customLabel
                        )?.toString()?.ifBlank { "Mobile" } ?: "Mobile"
                        scored.add(score to ContactMatch(name, number, label, contactId))
                    }
                }
            }
        } catch (_: Exception) {
        }
        return scored.sortedByDescending { it.first }.map { it.second }.take(6)
    }

    fun resolveContact(query: String): ContactMatch? = resolveContacts(query).firstOrNull()

    /**
     * Initiates a voice or video call using WhatsApp, WhatsApp Business (W4B), or Telegram via
     * Android ContactsContract.Data MIME types.
     * Strict rule: if the contact is not synced with that app, informs the user to sync it first.
     */
    fun placeVoipOrVideoCall(
        contact: ContactMatch,
        callApp: String,
        isVideoCall: Boolean,
        appResolver: AppResolver
    ): Pair<ActionResult, String> {
        if (!hasContactsPermission()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED) to
                "Contacts permission is required to make a ${if (isVideoCall) "video" else "voice"} call on $callApp. Please grant Contacts permission in Settings."
        }

        val lowerApp = callApp.lowercase(Locale.ROOT)
        val (pkgCandidates, mimeType, readableAppName) = when {
            lowerApp.contains("business") -> Triple(
                listOf("com.whatsapp.w4b", "com.whatsapp"),
                if (isVideoCall) WA_VIDEO_MIME else WA_VOICE_MIME,
                "WhatsApp Business"
            )
            lowerApp.contains("whatsapp") -> Triple(
                listOfNotNull(
                    appResolver.resolvePackageName("com.whatsapp"),
                    appResolver.resolvePackageName("com.whatsapp.w4b"),
                    "com.whatsapp",
                    "com.whatsapp.w4b"
                ).distinct(),
                if (isVideoCall) WA_VIDEO_MIME else WA_VOICE_MIME,
                "WhatsApp"
            )
            lowerApp.contains("telegram") -> Triple(
                listOf("org.telegram.messenger"),
                if (isVideoCall) TG_VIDEO_MIME else TG_VOICE_MIME,
                "Telegram"
            )
            else -> return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE) to
                "Direct ${if (isVideoCall) "video" else "voice"} calling on '$callApp' is not supported yet. Try WhatsApp or Telegram."
        }

        val installedPkg = pkgCandidates.firstOrNull { pkg ->
            try {
                context.packageManager.getLaunchIntentForPackage(pkg) != null
            } catch (_: Exception) {
                false
            }
        } ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND) to
            "$readableAppName is not installed on this device."

        val dataRowId = findContactDataRowId(contact, mimeType)
            ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND) to
                "${contact.displayName} is not synced with $readableAppName yet. Please sync your contacts inside $readableAppName and try again."

        return try {
            val dataUri = Uri.parse("content://com.android.contacts/data/$dataRowId")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(dataUri, mimeType)
                setPackage(installedPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val kind = if (isVideoCall) "video call" else "call"
            ActionResult(ExecutionState.COMPLETED) to
                "Starting $readableAppName $kind with ${contact.displayName}."
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to
                "Could not start $readableAppName call: ${e.message}"
        }
    }

    private fun findContactDataRowId(contact: ContactMatch, mimeType: String): Long? {
        val uri = ContactsContract.Data.CONTENT_URI
        val projection = arrayOf(ContactsContract.Data._ID)
        // Prefer matching by CONTACT_ID when available (avoids duplicate display-name ambiguity)
        if (!contact.contactId.isNullOrBlank()) {
            try {
                context.contentResolver.query(
                    uri,
                    projection,
                    "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
                    arrayOf(contact.contactId, mimeType),
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) return cursor.getLong(0)
                }
            } catch (_: Exception) {
            }
        }
        // Fallback: match by DISPLAY_NAME
        return try {
            context.contentResolver.query(
                uri,
                projection,
                "${ContactsContract.Data.MIMETYPE} = ? AND LOWER(${ContactsContract.Data.DISPLAY_NAME}) = ?",
                arrayOf(mimeType, contact.displayName.lowercase(Locale.ROOT)),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun placeCallToMatch(match: ContactMatch, simHint: String? = null): Pair<ActionResult, String> {
        val cleanNumber = match.phoneNumber.replace(Regex("[^+0-9]"), "")
        val uri = Uri.parse("tel:$cleanNumber")

        return try {
            if (hasCallPermission()) {
                val callIntent = Intent(Intent.ACTION_CALL, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    simHint?.let { hint ->
                        findPhoneAccountHandleForSim(hint)?.let { handle ->
                            putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                        }
                    }
                }
                context.startActivity(callIntent)
                val simNote = if (!simHint.isNullOrBlank()) " (SIM: $simHint)" else ""
                ActionResult(ExecutionState.COMPLETED) to "Calling ${match.displayName} ($cleanNumber)$simNote."
            } else {
                val dialIntent = Intent(Intent.ACTION_DIAL, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(dialIntent)
                ActionResult(ExecutionState.COMPLETED) to
                    "Opened dialer for ${match.displayName} ($cleanNumber). Grant Phone permission for direct hands-free calling."
            }
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Failed to place call: ${e.message}"
        }
    }

    @SuppressLint("MissingPermission")
    fun placeCall(contactOrNumber: String, simHint: String? = null): Pair<ActionResult, String> {
        val match = resolveContact(contactOrNumber)
            ?: return if (!hasContactsPermission() && !PHONE_REGEX.matches(contactOrNumber.trim())) {
                ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED) to
                    "Contacts permission is required to look up '$contactOrNumber'. Please grant Contacts permission in Settings."
            } else {
                ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND) to
                    "Could not find a contact matching '$contactOrNumber'."
            }
        return placeCallToMatch(match, simHint)
    }

    @SuppressLint("MissingPermission")
    private fun findPhoneAccountHandleForSim(simHint: String): android.telecom.PhoneAccountHandle? {
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return null
        return try {
            val subMgr = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
            val telecomMgr = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val subs = subMgr.activeSubscriptionInfoList.orEmpty()
            val lower = simHint.lowercase(Locale.ROOT)
            val matchedSub = when {
                lower.contains("1") -> subs.firstOrNull { it.simSlotIndex == 0 }
                lower.contains("2") -> subs.firstOrNull { it.simSlotIndex == 1 }
                else -> subs.firstOrNull {
                    it.carrierName?.toString()?.lowercase(Locale.ROOT)?.contains(lower) == true ||
                        it.displayName?.toString()?.lowercase(Locale.ROOT)?.contains(lower) == true
                }
            } ?: return null

            val accounts = telecomMgr.callCapablePhoneAccounts
            val simAccounts = accounts.filter { handle ->
                try {
                    val account = telecomMgr.getPhoneAccount(handle)
                    account != null && (account.capabilities and PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION) != 0
                } catch (_: Exception) {
                    true
                }
            }.ifEmpty { accounts }

            simAccounts.firstOrNull { handle ->
                handle.id.contains(matchedSub.subscriptionId.toString()) ||
                    handle.id.contains(matchedSub.iccId.orEmpty().takeLast(6))
            } ?: simAccounts.getOrNull(matchedSub.simSlotIndex)
        } catch (_: Exception) {
            null
        }
    }

    fun sendSms(contactOrNumber: String, message: String): Pair<ActionResult, String> {
        val match = resolveContact(contactOrNumber)
            ?: return if (!hasContactsPermission() && !PHONE_REGEX.matches(contactOrNumber.trim())) {
                ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED) to
                    "Contacts permission is required to send SMS to '$contactOrNumber'."
            } else {
                ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND) to
                    "Could not find contact '$contactOrNumber'."
            }

        val cleanNumber = match.phoneNumber.replace(Regex("[^+0-9]"), "")
        return try {
            if (hasSmsPermission()) {
                @Suppress("DEPRECATION")
                val smsManager = context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
                val parts = smsManager.divideMessage(message)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                val sentIntent = PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent("com.example.jarvix.SMS_SENT").setPackage(context.packageName),
                    flags
                )
                if (parts.size > 1) {
                    val sentIntents = ArrayList<PendingIntent>(parts.size).apply {
                        repeat(parts.size) { add(sentIntent) }
                    }
                    smsManager.sendMultipartTextMessage(cleanNumber, null, parts, sentIntents, null)
                } else {
                    smsManager.sendTextMessage(cleanNumber, null, message, sentIntent, null)
                }
                ActionResult(ExecutionState.COMPLETED) to "SMS queued for ${match.displayName}."
            } else {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$cleanNumber")).apply {
                    putExtra("sms_body", message)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(ExecutionState.COMPLETED) to
                    "Opened SMS composer for ${match.displayName}. Grant SMS permission for hands-free sending."
            }
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Failed to send SMS: ${e.message}"
        }
    }

    fun openWhatsAppMessage(
        contact: String,
        message: String,
        appResolver: AppResolver
    ): Triple<ActionResult, String, String?> {
        val waPkg = appResolver.resolvePackageName("WhatsApp")
            ?: appResolver.resolvePackageName("com.whatsapp.w4b")
            ?: appResolver.resolvePackageName("com.whatsapp")
        val match = resolveContact(contact)
        val encodedMsg = URLEncoder.encode(message, "UTF-8")

        return try {
            if (match != null) {
                val digits = match.phoneNumber.replace(Regex("[^0-9]"), "")
                val waUrl = "https://api.whatsapp.com/send?phone=$digits&text=$encodedMsg"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl)).apply {
                    if (waPkg != null) setPackage(waPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Triple(
                    ActionResult(ExecutionState.COMPLETED),
                    "Opened WhatsApp chat with ${match.displayName} with message ready.",
                    waPkg
                )
            } else if (waPkg != null) {
                val launch = context.packageManager.getLaunchIntentForPackage(waPkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (launch != null) {
                    context.startActivity(launch)
                    Triple(
                        ActionResult(ExecutionState.COMPLETED),
                        "Opened WhatsApp to search '$contact' and send message.",
                        waPkg
                    )
                } else {
                    Triple(ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND), "WhatsApp not launchable.", null)
                }
            } else {
                Triple(ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND), "WhatsApp is not installed.", null)
            }
        } catch (e: Exception) {
            Triple(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED), "Could not open WhatsApp: ${e.message}", null)
        }
    }

    companion object {
        private val PHONE_REGEX = Regex("""^[+]?[0-9\s\-()]{5,20}$""")
        const val WA_VOICE_MIME = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        const val WA_VIDEO_MIME = "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
        const val TG_VOICE_MIME = "vnd.android.cursor.item/vnd.org.telegram.messenger.android.call"
        const val TG_VIDEO_MIME = "vnd.android.cursor.item/vnd.org.telegram.messenger.android.call.video"
    }
}
