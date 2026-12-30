package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * User-authorized AccessibilityService used strictly for local device UI automation
 * requested by the user. Refuses to interact with password inputs, payment screens,
 * OTP prompts, or CAPTCHA challenges.
 */
class DoomAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.packageName?.toString()?.let { pkg ->
            _currentPackage.value = pkg
        }
    }

    override fun onInterrupt() {
        // No-op; user may have interrupted speech/interaction.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        _connected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        _connected.value = false
        super.onDestroy()
    }

    fun isSensitiveScreen(): Boolean {
        val root = rootInActiveWindow ?: return false
        return hasSensitiveNode(root)
    }

    fun readVisibleText(maxItems: Int = 40): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        if (hasSensitiveNode(root)) {
            return listOf("[Protected screen: password, payment, or verification fields hidden]")
        }
        val out = mutableListOf<String>()
        collectText(root, out, maxItems)
        return out
    }

    fun containsText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = target.trim().lowercase()
        if (needle.isEmpty()) return false
        return findNodeByText(root, needle, exact = false) != null
    }

    fun clickByText(target: String, exact: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        if (hasSensitiveNode(root)) return false
        val node = findNodeByText(root, target.trim().lowercase(), exact) ?: return false
        return clickNodeOrParent(node)
    }

    fun clickByContentDescContains(terms: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        if (hasSensitiveNode(root)) return false
        val lowered = terms.map { it.lowercase() }
        val node = findNode(root) { n ->
            val desc = n.contentDescription?.toString()?.lowercase().orEmpty()
            val txt = n.text?.toString()?.lowercase().orEmpty()
            lowered.any { term -> desc.contains(term) || txt == term }
        } ?: return false
        return clickNodeOrParent(node)
    }

    fun clickByViewIdContains(idSuffix: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (hasSensitiveNode(root)) return false
        val node = findNode(root) { n ->
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            id.endsWith(idSuffix.lowercase())
        } ?: return false
        return clickNodeOrParent(node)
    }

    fun typeIntoEditable(text: String, viewIdSuffix: String? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        if (hasSensitiveNode(root)) return false
        val node = if (!viewIdSuffix.isNullOrBlank()) {
            findNode(root) { n ->
                n.isEditable && (n.viewIdResourceName?.lowercase()?.endsWith(viewIdSuffix.lowercase()) == true)
            }
        } else {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                ?: findNode(root) { it.isEditable && !it.isPassword }
        } ?: return false

        if (node.isPassword) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun getEditableText(viewIdSuffix: String? = null): String? {
        val root = rootInActiveWindow ?: return null
        val node = if (!viewIdSuffix.isNullOrBlank()) {
            findNode(root) { n ->
                n.isEditable && (n.viewIdResourceName?.lowercase()?.endsWith(viewIdSuffix.lowercase()) == true)
            }
        } else {
            findNode(root) { it.isEditable && !it.isPassword }
        }
        return node?.text?.toString()
    }

    fun scroll(down: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val scrollable = findNode(root) { it.isScrollable } ?: return false
        val action = if (down) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return scrollable.performAction(action)
    }

    fun navigate(target: String): Boolean {
        return when (target.lowercase()) {
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            else -> performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            depth++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun hasSensitiveNode(root: AccessibilityNodeInfo): Boolean {
        val sensitiveWords = listOf("password", "passcode", "card number", "cvv", "captcha", "one-time password", "otp", "كلمه السر", "الرقم السري")
        return findNode(root) { n ->
            if (n.isPassword) return@findNode true
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) n.hintText?.toString() ?: "" else ""
            val label = "${n.text ?: ""} ${n.contentDescription ?: ""} $hint".lowercase()
            sensitiveWords.any { label.contains(it) }
        } != null
    }

    private fun collectText(node: AccessibilityNodeInfo, out: MutableList<String>, maxItems: Int) {
        if (out.size >= maxItems) return
        val txt = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val value = txt.ifEmpty { desc }
        if (value.isNotEmpty() && out.lastOrNull() != value && value.length <= 160) {
            out += value
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectText(child, out, maxItems)
            if (out.size >= maxItems) return
        }
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, needle: String, exact: Boolean): AccessibilityNodeInfo? {
        return findNode(root) { n ->
            val txt = n.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            if (exact) {
                txt == needle || desc == needle
            } else {
                txt.contains(needle) || desc.contains(needle)
            }
        }
    }

    private fun findNode(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findNode(child, predicate)
            if (match != null) return match
        }
        return null
    }

    companion object {
        @Volatile
        var instance: DoomAccessibilityService? = null
            private set

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        private val _currentPackage = MutableStateFlow("")
        val currentPackage: StateFlow<String> = _currentPackage.asStateFlow()

        fun isEnabledInSettings(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val target = "${context.packageName}/${DoomAccessibilityService::class.java.name}"
            return enabled.contains(target, ignoreCase = true)
        }
    }
}
