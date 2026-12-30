package com.example.automation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.data.ContactAliasEntity
import com.example.engine.ArabicNormalizer
import com.example.engine.DisambiguationOption
import com.example.engine.DisambiguationRequest
import com.example.engine.StepExecutionOutcome
import kotlinx.coroutines.delay

enum class WhatsAppOutcomeStatus {
    VERIFIED_SENT,
    COMPOSER_READY_USER_ACTION_REQUIRED,
    UNCERTAIN,
    FAILED
}

/**
 * Abstract platform bridge for WhatsApp launching and Accessibility UI inspection so
 * every execution outcome (VERIFIED_SENT, COMPOSER_READY_USER_ACTION_REQUIRED, UNCERTAIN, FAILED)
 * can be deterministically unit-tested without mocking static Android singletons.
 */
interface WhatsAppBridge {
    fun resolveInstalledPackage(): String?
    fun openDirectComposer(pkg: String, phoneDigits: String, message: String): Boolean
    fun launchWhatsApp(pkg: String): Boolean
    fun isAccessibilityReady(): Boolean
    fun isSensitiveScreen(): Boolean
    fun clickSend(): Boolean
    fun openGroupChat(groupName: String): Boolean
    fun typeDraft(message: String): Boolean
    fun getComposerDraft(): String
    fun containsMessageSnippet(snippet: String): Boolean
}

class AndroidWhatsAppBridge(private val context: Context) : WhatsAppBridge {
    override fun resolveInstalledPackage(): String? {
        val pm = context.packageManager
        return listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            pm.getLaunchIntentForPackage(pkg) != null
        }
    }

    override fun openDirectComposer(pkg: String, phoneDigits: String, message: String): Boolean {
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=$phoneDigits&text=${Uri.encode(message)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    override fun launchWhatsApp(pkg: String): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        return runCatching { context.startActivity(launch) }.isSuccess
    }

    override fun isAccessibilityReady(): Boolean = DoomAccessibilityService.instance != null

    override fun isSensitiveScreen(): Boolean = DoomAccessibilityService.instance?.isSensitiveScreen() ?: false

    override fun clickSend(): Boolean {
        val svc = DoomAccessibilityService.instance ?: return false
        return svc.clickByViewIdContains(":id/send") ||
            svc.clickByContentDescContains(listOf("send", "إرسال", "ارسال"))
    }

    override fun openGroupChat(groupName: String): Boolean {
        val svc = DoomAccessibilityService.instance ?: return false
        if (svc.clickByText(groupName, exact = false)) return true
        val searched = svc.clickByViewIdContains(":id/menuitem_search") ||
            svc.clickByContentDescContains(listOf("search", "بحث"))
        if (!searched) return false
        Thread.sleep(450L)
        if (!svc.typeIntoEditable(groupName)) return false
        Thread.sleep(750L)
        return svc.clickByText(groupName, exact = false)
    }

    override fun typeDraft(message: String): Boolean {
        val svc = DoomAccessibilityService.instance ?: return false
        return svc.typeIntoEditable(message, ":id/entry") || svc.typeIntoEditable(message)
    }

    override fun getComposerDraft(): String {
        val svc = DoomAccessibilityService.instance ?: return ""
        return svc.getEditableText(":id/entry")?.trim().orEmpty()
    }

    override fun containsMessageSnippet(snippet: String): Boolean {
        val svc = DoomAccessibilityService.instance ?: return false
        return svc.containsText(snippet)
    }
}

/**
 * Automates WhatsApp contact and group messaging with strict outcome honesty:
 * - VERIFIED_SENT: ONLY when send was clicked, composer cleared, AND the message snippet
 *   appeared on screen (delivery receipt to the recipient is NOT claimed).
 * - COMPOSER_READY_USER_ACTION_REQUIRED: composer opened/drafted, user must tap Send manually
 *   (NEVER reported as SUCCEEDED).
 * - UNCERTAIN: Send was tapped, but post-send verification could not confirm it (never auto-retried).
 * - FAILED: recipient missing, WhatsApp not installed, locked screen, or UI step failed.
 */
class WhatsAppAutomator(
    private val context: Context,
    private val bridge: WhatsAppBridge = AndroidWhatsAppBridge(context),
    private val uiRenderDelayMs: Long = 1600L,
    private val postSendVerifyDelayMs: Long = 1100L
) {

    fun findCandidates(
        query: String,
        isGroup: Boolean,
        savedContacts: List<ContactAliasEntity>
    ): List<DisambiguationOption> {
        val normQuery = ArabicNormalizer.normalize(query)
        val rawDigits = ArabicNormalizer.digitsOnly(query)
        if (rawDigits.count { it.isDigit() } >= 8 && !isGroup) {
            return listOf(
                DisambiguationOption(
                    id = "phone_$rawDigits",
                    label = query.trim(),
                    target = normalizePhone(rawDigits),
                    isGroup = false
                )
            )
        }

        val matches = mutableListOf<DisambiguationOption>()

        for (c in savedContacts) {
            if (isGroup && !c.isWhatsAppGroup) continue
            if (!isGroup && c.isWhatsAppGroup) continue
            val hit = c.aliasList().any { alias ->
                val n = ArabicNormalizer.normalize(alias)
                n == normQuery || (normQuery.length >= 2 && (n.contains(normQuery) || normQuery.contains(n)))
            }
            if (hit) {
                matches += DisambiguationOption(
                    id = c.id,
                    label = if (c.isWhatsAppGroup) "${c.displayName} (Group)" else "${c.displayName} · ${c.phoneNumber}",
                    target = if (c.isWhatsAppGroup) c.displayName else normalizePhone(c.phoneNumber),
                    isGroup = c.isWhatsAppGroup
                )
            }
        }

        if (!isGroup && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            matches += queryDeviceContacts(normQuery)
        }

        return matches.distinctBy { "${it.isGroup}:${it.target.lowercase()}" }
    }

    suspend fun sendDirectOrGroup(
        planId: String,
        stepIndex: Int,
        recipientQuery: String,
        message: String,
        isGroup: Boolean,
        savedContacts: List<ContactAliasEntity>,
        preselectedTarget: String? = null
    ): StepExecutionOutcome {
        if (message.isBlank()) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: Message text is empty.")
        }
        val target = preselectedTarget ?: run {
            val candidates = findCandidates(recipientQuery, isGroup, savedContacts)
            when {
                candidates.size > 1 -> {
                    return StepExecutionOutcome.NeedsClarification(
                        DisambiguationRequest(
                            planId = planId,
                            stepIndex = stepIndex,
                            query = recipientQuery,
                            message = message,
                            isGroup = isGroup,
                            options = candidates.take(6)
                        )
                    )
                }
                candidates.size == 1 -> candidates.first().target
                isGroup -> recipientQuery.trim()
                else -> return StepExecutionOutcome.Failed(
                    "${WhatsAppOutcomeStatus.FAILED.name}: No matching contact found for '$recipientQuery'."
                )
            }
        }

        val whatsAppPkg = bridge.resolveInstalledPackage()
            ?: return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: WhatsApp is not installed on this device.")

        return if (isGroup) {
            sendGroupMessage(whatsAppPkg, target, message)
        } else {
            sendDirectMessage(whatsAppPkg, target, message)
        }
    }

    private suspend fun sendDirectMessage(
        pkg: String,
        phone: String,
        message: String
    ): StepExecutionOutcome {
        val cleanPhone = normalizePhone(phone).removePrefix("+")
        if (cleanPhone.length < 7) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: Invalid phone number for WhatsApp recipient.")
        }

        if (!bridge.openDirectComposer(pkg, cleanPhone, message)) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: Could not open WhatsApp chat composer.")
        }

        if (!bridge.isAccessibilityReady()) {
            return StepExecutionOutcome.ComposerReady(
                "${WhatsAppOutcomeStatus.COMPOSER_READY_USER_ACTION_REQUIRED.name}: WhatsApp opened with draft ready. Tap Send manually — message was NOT sent."
            )
        }

        if (uiRenderDelayMs > 0L) delay(uiRenderDelayMs)
        if (bridge.isSensitiveScreen()) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: WhatsApp screen is locked or protected.")
        }

        if (!bridge.clickSend()) {
            return StepExecutionOutcome.ComposerReady(
                "${WhatsAppOutcomeStatus.COMPOSER_READY_USER_ACTION_REQUIRED.name}: Chat opened, but the Send button could not be located. Tap Send manually — message was NOT sent."
            )
        }

        if (postSendVerifyDelayMs > 0L) delay(postSendVerifyDelayMs)
        val remainingDraft = bridge.getComposerDraft()
        val snippetVisible = bridge.containsMessageSnippet(message.trim().take(24))
        return if (remainingDraft.isEmpty() && snippetVisible) {
            StepExecutionOutcome.Succeeded(
                "${WhatsAppOutcomeStatus.VERIFIED_SENT.name}: Send action verified on screen (composer cleared and message visible; recipient delivery receipt not checked)."
            )
        } else {
            StepExecutionOutcome.Uncertain(
                "${WhatsAppOutcomeStatus.UNCERTAIN.name}: Send was tapped, but screen verification could not confirm sending. Do not auto-retry."
            )
        }
    }

    private suspend fun sendGroupMessage(
        pkg: String,
        groupName: String,
        message: String
    ): StepExecutionOutcome {
        if (!bridge.launchWhatsApp(pkg)) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: Unable to launch WhatsApp.")
        }

        if (!bridge.isAccessibilityReady()) {
            return StepExecutionOutcome.Failed(
                "${WhatsAppOutcomeStatus.FAILED.name}: WhatsApp opened. Accessibility Service is required to open group '$groupName' and draft the message."
            )
        }

        if (uiRenderDelayMs > 0L) delay(uiRenderDelayMs)
        if (bridge.isSensitiveScreen()) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: WhatsApp is locked or protected.")
        }

        if (!bridge.openGroupChat(groupName)) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: Could not find WhatsApp group '$groupName' on screen.")
        }

        if (uiRenderDelayMs > 0L) delay((uiRenderDelayMs / 2L).coerceAtLeast(100L))
        if (!bridge.typeDraft(message)) {
            return StepExecutionOutcome.Failed("${WhatsAppOutcomeStatus.FAILED.name}: Opened '$groupName', but could not type into the message box.")
        }

        if (postSendVerifyDelayMs > 0L) delay((postSendVerifyDelayMs / 3L).coerceAtLeast(50L))
        if (!bridge.clickSend()) {
            return StepExecutionOutcome.ComposerReady(
                "${WhatsAppOutcomeStatus.COMPOSER_READY_USER_ACTION_REQUIRED.name}: Message drafted in group '$groupName'. Tap Send manually — message was NOT sent."
            )
        }

        if (postSendVerifyDelayMs > 0L) delay(postSendVerifyDelayMs)
        val remainingDraft = bridge.getComposerDraft()
        val snippetVisible = bridge.containsMessageSnippet(message.trim().take(24))
        return if (remainingDraft.isEmpty() && snippetVisible) {
            StepExecutionOutcome.Succeeded(
                "${WhatsAppOutcomeStatus.VERIFIED_SENT.name}: Send action verified in group '$groupName' (composer cleared and message visible; delivery receipt not checked)."
            )
        } else {
            StepExecutionOutcome.Uncertain(
                "${WhatsAppOutcomeStatus.UNCERTAIN.name}: Send was tapped in group '$groupName', but screen verification could not confirm sending. Do not auto-retry."
            )
        }
    }

    private fun queryDeviceContacts(normQuery: String): List<DisambiguationOption> {
        if (normQuery.length < 2) return emptyList()
        val found = mutableListOf<DisambiguationOption>()
        runCatching {
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )
            cursor?.use {
                while (it.moveToNext() && found.size < 6) {
                    val id = it.getString(0).orEmpty()
                    val name = it.getString(1).orEmpty()
                    val num = it.getString(2).orEmpty()
                    val normName = ArabicNormalizer.normalize(name)
                    if (normName.contains(normQuery) || normQuery.contains(normName)) {
                        found += DisambiguationOption(
                            id = "sys_$id",
                            label = "$name · $num",
                            target = normalizePhone(num),
                            isGroup = false
                        )
                    }
                }
            }
        }
        return found
    }

    private fun normalizePhone(raw: String): String {
        return raw.filter { it.isDigit() || it == '+' }.trim()
    }
}
