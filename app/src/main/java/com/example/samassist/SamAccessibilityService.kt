package com.example.samassist

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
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

    /**
     * Taps the on-screen element that best matches what was said. [targets] are the recogniser's
     * alternative hearings, best first; the first one that matches anything wins.
     * Returns the label that was tapped, or null if nothing matched.
     */
    fun tapText(targets: List<String>): String? {
        val nodes = visibleLabelledNodes()
        for (target in targets) {
            val hit = ScreenMatcher.best(target, nodes) ?: continue
            if (click(hit.node)) return hit.label
        }
        return null
    }

    /** Every visible element with a text, description, hint or readable id, across all windows. */
    private fun visibleLabelledNodes(): List<ScreenMatcher.Labelled> {
        // The active app first, then other windows (keyboard, system bars, notification shade).
        val active = rootInActiveWindow
        val roots = buildList {
            active?.let { add(it) }
            windows.orEmpty().mapNotNull { it.root }.filter { it != active }.forEach { add(it) }
        }
        val out = ArrayList<ScreenMatcher.Labelled>()
        roots.forEachIndexed { windowRank, root -> collectLabelled(root, windowRank, out) }
        return out
    }

    private fun collectLabelled(
        node: AccessibilityNodeInfo?, windowRank: Int, out: MutableList<ScreenMatcher.Labelled>
    ) {
        if (node == null || !node.isVisibleToUser) return
        val clickable = hasClickableSelfOrParent(node)
        node.text?.toString()?.let { out += ScreenMatcher.Labelled(node, it, clickable, windowRank, 0) }
        node.contentDescription?.toString()?.let { out += ScreenMatcher.Labelled(node, it, clickable, windowRank, 0) }
        node.hintText?.toString()?.let { out += ScreenMatcher.Labelled(node, it, clickable, windowRank, 1) }
        // "com.app:id/search_button" -> "search button", for icon buttons with no label.
        node.viewIdResourceName?.substringAfter(":id/")?.replace('_', ' ')?.let {
            out += ScreenMatcher.Labelled(node, it, clickable, windowRank, 2)
        }
        for (i in 0 until node.childCount) collectLabelled(node.getChild(i), windowRank, out)
    }

    private fun hasClickableSelfOrParent(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable) return true
            n = n.parent
        }
        return false
    }

    /**
     * Clicks through the accessibility API when the element (or a parent) says it's clickable.
     * Otherwise, or if the app ignores that, taps the middle of the element like a finger would.
     */
    private fun click(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        return tapCentre(node)
    }

    private fun tapCentre(node: AccessibilityNodeInfo): Boolean {
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(gesture, null, null)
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
