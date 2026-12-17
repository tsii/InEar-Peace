package de.klangraum.sued

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Minimal UiAutomator replacement built on [android.app.UiAutomation].
 *
 * Used for the real system permission dialog and the system add-tile prompt
 * without adding a new dependency. It searches every interactive window and
 * clicks the first node whose text/content description matches [labels].
 */
class UiAuto {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation

    init {
        runCatching {
            val info = automation.serviceInfo
            if (info != null) {
                info.flags = info.flags or
                    android.accessibilityservice.AccessibilityServiceInfo
                        .FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                automation.serviceInfo = info
            }
        }
    }

    fun clickAny(labels: List<String>, timeoutMs: Long = 5_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val node = findAny(labels)
            if (node != null) {
                if (clickNode(node)) return true
            }
            Thread.sleep(100)
        }
        return false
    }

    fun hasAny(labels: List<String>): Boolean = findAny(labels) != null

    fun waitForAny(labels: List<String>, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (hasAny(labels)) return true
            Thread.sleep(100)
        }
        return false
    }

    /** Dismisses leftover system permission/tile prompts between tests. */
    fun dismissSystemPrompts() {
        clickAny(
            listOf(
                "Do not add tile",
                "Don't add tile",
                "Don't allow",
                "Don’t allow",
                "Nicht zulassen",
                "Deny",
                "Ablehnen",
                "Cancel",
                "Abbrechen",
            ),
            timeoutMs = 1_500,
        )
    }

    /** Returns the full text of the first node containing [fragment]. */
    fun findTextContaining(fragment: String): String? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching { automation.rootInActiveWindow?.let(roots::add) }
        runCatching {
            automation.windows?.forEach { window: AccessibilityWindowInfo ->
                window.root?.let(roots::add)
            }
        }
        for (root in roots) {
            val found = findContaining(root, fragment)
            if (found != null) return found
        }
        return null
    }

    private fun findContaining(
        node: AccessibilityNodeInfo,
        fragment: String,
    ): String? {
        val text = node.text?.toString().orEmpty()
        if (text.contains(fragment)) return text
        val description = node.contentDescription?.toString().orEmpty()
        if (description.contains(fragment)) return description
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findContaining(child, fragment)
            if (found != null) return found
        }
        return null
    }

    fun allTexts(): List<String> {
        val result = mutableListOf<String>()
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching { automation.rootInActiveWindow?.let(roots::add) }
        runCatching {
            automation.windows?.forEach { window: AccessibilityWindowInfo ->
                window.root?.let(roots::add)
            }
        }
        fun walk(node: AccessibilityNodeInfo) {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let(result::add)
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(result::add)
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(::walk)
            }
        }
        roots.forEach(::walk)
        return result
    }

    fun findAny(labels: List<String>): AccessibilityNodeInfo? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching { automation.rootInActiveWindow?.let(roots::add) }
        runCatching {
            automation.windows?.forEach { window: AccessibilityWindowInfo ->
                window.root?.let(roots::add)
            }
        }
        for (root in roots) {
            val found = findIn(root, labels)
            if (found != null) return found
        }
        return null
    }

    private fun findIn(
        node: AccessibilityNodeInfo,
        labels: List<String>,
    ): AccessibilityNodeInfo? {
        val text = node.text?.toString().orEmpty()
        val description = node.contentDescription?.toString().orEmpty()
        if (labels.any { label ->
                text.contains(label, ignoreCase = true) ||
                    description.contains(label, ignoreCase = true)
            }
        ) {
            return node
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findIn(child, labels)
            if (found != null) return found
        }
        return null
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable && current.isEnabled) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        // Fall back to a coordinate tap on the node centre.
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) return false
        return automation.injectInputEvent(
            android.view.MotionEvent.obtain(
                android.os.SystemClock.uptimeMillis(),
                android.os.SystemClock.uptimeMillis(),
                android.view.MotionEvent.ACTION_DOWN,
                rect.centerX().toFloat(),
                rect.centerY().toFloat(),
                0,
            ),
            true,
        ) && automation.injectInputEvent(
            android.view.MotionEvent.obtain(
                android.os.SystemClock.uptimeMillis(),
                android.os.SystemClock.uptimeMillis() + 50,
                android.view.MotionEvent.ACTION_UP,
                rect.centerX().toFloat(),
                rect.centerY().toFloat(),
                0,
            ),
            true,
        )
    }
}