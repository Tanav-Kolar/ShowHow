package app.showhow

import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Debug-only logcat dump of the screen tree and of taps. Never writes to disk.
 * Release builds log nothing: every entry point returns early on BuildConfig.DEBUG (a compile-time false),
 * and R8 also strips android.util.Log (see proguard-rules.pro).
 */
object TreeDump {
    private const val TREE = "SHOWHOW_TREE"
    private const val CLICK = "SHOWHOW_CLICK"
    private const val MAX_DEPTH = 50

    fun tree(root: AccessibilityNodeInfo?) {
        if (!BuildConfig.DEBUG || root == null) return
        Log.d(TREE, "=== window ${root.packageName} ===")
        walk(root, 0)
        recycle(root)
    }

    fun click(event: AccessibilityEvent) {
        if (!BuildConfig.DEBUG) return
        val node = event.source
        if (node != null) {
            Log.d(CLICK, describe(node))
            recycle(node)
        } else {
            // The tapped view is often gone by the time we ask (e.g. the tap navigates away): use the event's own fields.
            val text = if (event.isPassword) "<password>" else event.text
            val desc = if (event.isPassword) "<password>" else event.contentDescription
            Log.d(CLICK, "${event.className} (source gone) pkg=${event.packageName} text=\"$text\" desc=\"$desc\"")
        }
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int) {
        if (depth >= MAX_DEPTH) {
            Log.d(TREE, "  ".repeat(depth) + "... (max depth $MAX_DEPTH reached)")
            return
        }
        Log.d(TREE, "  ".repeat(depth) + describe(node))
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            walk(child, depth + 1)
            recycle(child)
        }
    }

    private fun describe(n: AccessibilityNodeInfo): String {
        val bounds = android.graphics.Rect().also { n.getBoundsInScreen(it) }
        // Password text and contentDescription are never logged, even in debug.
        val text = if (n.isPassword) "<password>" else n.text
        val desc = if (n.isPassword) "<password>" else n.contentDescription
        return "${n.className} id=${n.viewIdResourceName} text=\"$text\" desc=\"$desc\" " +
            "clickable=${n.isClickable} password=${n.isPassword} visible=${n.isVisibleToUser} bounds=${bounds.toShortString()}"
    }

    // recycle() is a no-op from API 33 but needed on API 26-32.
    @Suppress("DEPRECATION")
    private fun recycle(n: AccessibilityNodeInfo) = n.recycle()
}
