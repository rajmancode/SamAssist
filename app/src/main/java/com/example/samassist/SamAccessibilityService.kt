package com.example.samassist

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * The "hands and eyes" of SamAssist. Once the user enables it in Android's accessibility
 * settings, it can read what is on screen and perform taps, scrolls and global actions.
 * [VoiceService] calls into it through [instance].
 */
class SamAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SamAccessibilityService? = null

        private const val MAX_READ_CHARS = 2000
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not needed: the screen is read on demand via rootInActiveWindow.
    }

    override fun onInterrupt() {}

    // ---- Global actions -------------------------------------------------------------------

    fun goBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun showRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun showNotifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    /** Starts the best-matching installed app. Returns its name, or null if none matched. */
    fun openApp(spoken: String): String? {
        val match = AppLauncher.find(this, spoken) ?: return null
        return try {
            // Starting from an enabled accessibility service is allowed even from the background.
            startActivity(match.intent)
            match.label
        } catch (e: Exception) {
            null
        }
    }

    // ---- Reading the screen ---------------------------------------------------------------

    /** All visible text on the current screen, in reading order. Password fields are skipped. */
    fun readScreen(): String {
        val root = rootInActiveWindow ?: return ""
        val parts = ArrayList<String>()
        collectText(root, parts)
        return parts.joinToString(". ").take(MAX_READ_CHARS)
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || !node.isVisibleToUser) return
        if (!node.isPassword) {
            val label = node.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                ?: node.contentDescription?.toString()?.trim()
            if (!label.isNullOrEmpty() && label != out.lastOrNull()) out.add(label)
        }
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), out)
        }
    }

    // ---- Interacting with the screen ------------------------------------------------------

    /** Taps the first clickable element whose text or description contains [target]. */
    fun tapText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        for (node in root.findAccessibilityNodeInfosByText(target)) {
            var n: AccessibilityNodeInfo? = node
            while (n != null && !n.isClickable) n = n.parent
            if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return false
    }

    fun scroll(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findScrollable(root) ?: return false
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return node.performAction(action)
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findScrollable(child)?.let { return it }
        }
        return null
    }

    /** Appends [text] to the text box that currently has input focus. */
    fun typeText(text: String): Boolean {
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val existing = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
        val combined = if (existing.isEmpty()) text else "$existing $text"
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}
