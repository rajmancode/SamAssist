package com.example.samassist

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView

/**
 * The "hands and eyes" of SamAssist. Once the user enables it in Android's accessibility
 * settings, it can read what is on screen and perform taps, swipes, scrolls and global actions.
 * [VoiceService] calls into it through [instance].
 */
class SamAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SamAccessibilityService? = null

        private const val MAX_READ_CHARS = 2000
        private const val MAX_NUMBERS = 99
        private const val NUMBERS_TIMEOUT_MS = 30_000L
        private const val MAX_AI_ELEMENTS = 80
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hideNumbers()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hideNumbers()
        instance = null
        super.onDestroy()
    }

    /** When the screen last changed; used to wait until it settles after an action. */
    @Volatile
    var lastEventAt = 0L
        private set

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && event.packageName != packageName) lastEventAt = System.currentTimeMillis()
        // Nothing to do per event; the screen is read on demand. Receiving events still matters:
        // it keeps Android's cached copy of the screen fresh, so taps find what's there now.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && overlay != null) {
            // A new screen opened, so the numbers no longer point at the right things.
            handler.postDelayed({
                if (overlay != null) {
                    hideNumbers()
                    numbered = emptyList()
                }
            }, 300)
        }
    }

    override fun onInterrupt() {}

    // ---- Global actions -------------------------------------------------------------------

    fun goBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun showRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun showNotifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun showQuickSettings() = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun takeScreenshot(): Boolean =
        Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)

    fun lockScreen(): Boolean =
        Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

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

    /** Starts any activity from here, which is allowed even while SamAssist is in the background. */
    fun launch(intent: Intent): Boolean = try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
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

    // ---- Tapping by name ------------------------------------------------------------------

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

    /** Labels on screen closest to [target], for telling the user what Sam can see. */
    fun closestLabels(target: String, count: Int = 3): List<String> =
        ScreenMatcher.closest(target, visibleLabelledNodes(), count)

    /** Presses a visible Play / Resume button, if there is one. */
    fun tapPlayButton(): Boolean {
        val nodes = visibleLabelledNodes().filter { it.source == 0 }
        val play = nodes.firstOrNull {
            val l = ScreenMatcher.normalise(it.label)
            l == "play" || l == "play video" || l == "resume" || l.startsWith("play (") || l == "play button"
        } ?: return false
        return click(play.node)
    }

    /** Every visible element with a text, description, hint or readable id, across all windows. */
    private fun visibleLabelledNodes(): List<ScreenMatcher.Labelled> {
        val out = ArrayList<ScreenMatcher.Labelled>()
        allRoots().forEachIndexed { windowRank, root -> collectLabelled(root, windowRank, out) }
        return out
    }

    /** The app in front first, then other windows (keyboard, system bars, notification shade). */
    private fun allRoots(): List<AccessibilityNodeInfo> {
        val active = rootInActiveWindow
        return buildList {
            active?.let { add(it) }
            windows.orEmpty().mapNotNull { it.root }.filter { it != active }.forEach { add(it) }
        }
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
     * Taps the middle of the element, exactly like a finger. Many apps ignore the accessibility
     * "click" request, but none can tell a real tap from this. Falls back to the click request
     * if the tap can't be sent (e.g. the element has no size on screen).
     */
    fun click(node: AccessibilityNodeInfo): Boolean {
        node.refresh()
        if (tapCentre(node)) return true
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        return n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun tapCentre(node: AccessibilityNodeInfo): Boolean {
        val r = Rect()
        node.getBoundsInScreen(r)
        val screen = screenBounds()
        if (!r.intersect(screen) || r.width() < 2 || r.height() < 2) return false
        return tapAt(r.exactCenterX(), r.exactCenterY())
    }

    private fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun screenBounds(): Rect {
        val m = resources.displayMetrics
        return Rect(0, 0, m.widthPixels, m.heightPixels + navBarAllowance())
    }

    // Display metrics can exclude the navigation bar; allow a little extra at the bottom.
    private fun navBarAllowance(): Int = (64 * resources.displayMetrics.density).toInt()

    // ---- Swipes and scrolling -------------------------------------------------------------

    /** Swipes like a finger. "Up" moves the content up (next item in Shorts, TikTok, Reels). */
    fun swipe(direction: SwipeDirection): Boolean {
        val m = resources.displayMetrics
        val w = m.widthPixels.toFloat()
        val h = m.heightPixels.toFloat()
        val (x1, y1, x2, y2) = when (direction) {
            SwipeDirection.UP -> listOf(w / 2, h * 0.75f, w / 2, h * 0.25f)
            SwipeDirection.DOWN -> listOf(w / 2, h * 0.3f, w / 2, h * 0.8f)
            SwipeDirection.LEFT -> listOf(w * 0.85f, h / 2, w * 0.15f, h / 2)
            SwipeDirection.RIGHT -> listOf(w * 0.15f, h / 2, w * 0.85f, h / 2)
        }
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 250))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun scroll(forward: Boolean): Boolean {
        val root = rootInActiveWindow
        val node = root?.let { findScrollable(it) }
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        if (node != null && node.performAction(action)) return true
        // Nothing reports itself as scrollable (common in games, web pages, custom lists): swipe.
        return swipe(if (forward) SwipeDirection.UP else SwipeDirection.DOWN)
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findScrollable(child)?.let { return it }
        }
        return null
    }

    // ---- Numbers overlay ("show numbers", then "tap 3") -----------------------------------

    private var overlay: View? = null
    private var numbered: List<AccessibilityNodeInfo> = emptyList()
    private val hideRunnable = Runnable { hideNumbers() }

    /** Puts a number on every tappable thing on screen. Returns how many were numbered. */
    fun showNumbers(): Int {
        hideNumbers()
        val screen = screenBounds()
        val found = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
        for (root in allRoots()) collectClickable(root, screen, found)
        // Top-to-bottom, left-to-right, so numbers read in a natural order.
        val targets = found
            .distinctBy { it.second.flattenToString() }
            .sortedWith(compareBy({ it.second.top / 40 }, { it.second.left }))
            .take(MAX_NUMBERS)
        if (targets.isEmpty()) return 0

        val wm = getSystemService(WindowManager::class.java)
        val root = FrameLayout(this)
        val density = resources.displayMetrics.density
        targets.forEachIndexed { i, (_, r) ->
            val label = TextView(this).apply {
                text = (i + 1).toString()
                setTextColor(Color.parseColor("#0F2A44"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = (22 * density).toInt()
                setPadding((5 * density).toInt(), (1 * density).toInt(), (5 * density).toInt(), (1 * density).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 6 * density
                    setColor(Color.parseColor("#F59E0B"))
                    setStroke((1.5f * density).toInt(), Color.WHITE)
                }
            }
            root.addView(label, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = r.left
                topMargin = r.top
            })
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(root, lp)
        } catch (e: Exception) {
            return 0
        }
        // If the overlay window doesn't start at the very top-left, shift the badges to match.
        root.post {
            val loc = IntArray(2)
            root.getLocationOnScreen(loc)
            if (loc[0] != 0 || loc[1] != 0) {
                for (i in 0 until root.childCount) {
                    val p = root.getChildAt(i).layoutParams as FrameLayout.LayoutParams
                    p.leftMargin -= loc[0]
                    p.topMargin -= loc[1]
                }
                root.requestLayout()
            }
        }
        overlay = root
        numbered = targets.map { it.first }
        handler.postDelayed(hideRunnable, NUMBERS_TIMEOUT_MS)
        return targets.size
    }

    private fun collectClickable(
        node: AccessibilityNodeInfo?, screen: Rect, out: MutableList<Pair<AccessibilityNodeInfo, Rect>>
    ) {
        if (node == null || !node.isVisibleToUser) return
        if (node.isClickable || node.isCheckable || node.isEditable) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.intersect(screen) && r.width() > 8 && r.height() > 8) out += node to r
        }
        for (i in 0 until node.childCount) collectClickable(node.getChild(i), screen, out)
    }

    fun hideNumbers() {
        handler.removeCallbacks(hideRunnable)
        overlay?.let {
            try {
                getSystemService(WindowManager::class.java).removeView(it)
            } catch (e: Exception) {
            }
        }
        overlay = null
    }

    val numbersShowing: Boolean get() = overlay != null

    /** Taps the element numbered [n] by [showNumbers]. */
    fun tapNumber(n: Int): Boolean {
        val node = numbered.getOrNull(n - 1) ?: return false
        hideNumbers()
        numbered = emptyList()
        return click(node)
    }

    // ---- For the AI ------------------------------------------------------------------------

    /** Waits until nothing on screen has changed for [quietMs], at most [maxMs]. Call off the main thread. */
    fun waitForQuiet(quietMs: Long = 500, maxMs: Long = 4000) {
        val start = System.currentTimeMillis()
        Thread.sleep(250)
        while (System.currentTimeMillis() - start < maxMs) {
            if (System.currentTimeMillis() - lastEventAt >= quietMs) return
            Thread.sleep(100)
        }
    }

    /** The app in front, as a list of labelled elements the AI can refer to by number. */
    fun snapshot(): com.example.samassist.agent.ScreenSnapshot {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        val out = ArrayList<com.example.samassist.agent.ScreenElement>()
        val screen = screenBounds()
        // The app first; then the keyboard and system windows, which can matter too.
        for (r in allRoots()) {
            if (out.size >= MAX_AI_ELEMENTS) break
            collectForAi(r, insideClickable = false, screen, out)
        }
        return com.example.samassist.agent.ScreenSnapshot(appName, out)
    }

    private fun collectForAi(
        node: AccessibilityNodeInfo?, insideClickable: Boolean, screen: Rect,
        out: MutableList<com.example.samassist.agent.ScreenElement>
    ) {
        if (node == null || !node.isVisibleToUser || out.size >= MAX_AI_ELEMENTS) return
        val r = Rect()
        node.getBoundsInScreen(r)
        if (!Rect.intersects(r, screen)) return

        val own = (node.text?.toString()?.takeIf { it.isNotBlank() && !node.isPassword }
            ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() })?.trim()
        val actionable = node.isClickable || node.isCheckable || node.isEditable || node.isLongClickable
        val kind = when {
            node.isEditable -> "input"
            node.isCheckable -> "toggle"
            node.className?.contains("Button") == true || node.className?.contains("ImageView") == true -> "button"
            actionable -> "item"
            else -> "text"
        }

        if (actionable) {
            // A tappable row usually has no text of its own; name it after the text inside it,
            // e.g. a chat row becomes "Mum - See you Sunday - 09:12".
            val label = when {
                node.isEditable -> own ?: node.hintText?.toString() ?: idName(node) ?: "text box"
                own != null -> own
                else -> childTexts(node).joinToString(" - ").ifBlank { null } ?: idName(node)
            }
            if (label != null) {
                val state = when {
                    node.isCheckable -> if (node.isChecked) "on" else "off"
                    node.isSelected -> "selected"
                    else -> null
                }
                out += com.example.samassist.agent.ScreenElement(out.size + 1, label.take(100), kind, true, state, node)
            }
        } else if (own != null && !insideClickable) {
            out += com.example.samassist.agent.ScreenElement(out.size + 1, own.take(200), "text", false, null, node)
        }
        for (i in 0 until node.childCount) {
            collectForAi(node.getChild(i), insideClickable || actionable, screen, out)
        }
    }

    private fun childTexts(node: AccessibilityNodeInfo, out: MutableList<String> = ArrayList(), depth: Int = 0): List<String> {
        if (depth > 6 || out.size >= 4) return out
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            if (!c.isVisibleToUser) continue
            (c.text?.toString() ?: c.contentDescription?.toString())?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (it !in out) out += it.take(60)
            }
            if (out.size >= 4) break
            childTexts(c, out, depth + 1)
        }
        return out
    }

    private fun idName(node: AccessibilityNodeInfo): String? =
        node.viewIdResourceName?.substringAfter(":id/")?.replace('_', ' ')?.takeIf { it.length > 1 }

    /** Types into a specific text box (focusing it first), or the focused one if [node] is null. */
    fun typeInto(node: AccessibilityNodeInfo?, text: String): Boolean {
        val field = node?.also {
            it.refresh()
            it.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!it.isFocused) click(it)
        } ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    // ---- Typing ---------------------------------------------------------------------------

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
