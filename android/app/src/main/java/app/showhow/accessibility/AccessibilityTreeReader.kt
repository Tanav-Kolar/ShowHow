package app.showhow.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.showhow.InteractionKind
import app.showhow.Rect4
import app.showhow.ScreenSnapshot
import app.showhow.UiElement
import app.showhow.UiInteraction

/**
 * The ONLY class in `src/main` allowed to read [AccessibilityNodeInfo] / [AccessibilityWindowInfo].
 * Copies trees into immutable [ScreenSnapshot]s, strips `isPassword` fields at the boundary,
 * and recycles every node immediately. Never calls `performAction`.
 */
object AccessibilityTreeReader {
    const val MAX_DEPTH = 50
    const val MAX_ELEMENTS = 600

    fun captureActiveScreen(service: AccessibilityService, selfPackage: String): ScreenSnapshot? {
        val root = activeAppRootNode(service, selfPackage) ?: return null
        return capture(root)
    }

    fun capture(root: AccessibilityNodeInfo?, nowMs: Long = System.currentTimeMillis()): ScreenSnapshot? {
        if (root == null) return null
        val pkg = root.packageName?.toString().orEmpty()
        val elements = ArrayList<UiElement>(64)
        var truncated = false
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
            if (depth >= MAX_DEPTH || elements.size >= MAX_ELEMENTS) {
                truncated = true
                return
            }
            val id = elements.size
            node.getBoundsInScreen(rect)
            val isPassword = node.isPassword
            val text = if (isPassword) null else node.text?.toString()
            val desc = if (isPassword) null else node.contentDescription?.toString()
            val scrollable = node.isScrollable
            val actions = if (scrollable) node.actionList else emptyList()
            val canForward = scrollable && actions.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id
            }
            val canBackward = scrollable && actions.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id
            }
            val rangePercent = node.rangeInfo?.let { r ->
                val span = r.max - r.min
                if (span > 0f) (((r.current - r.min) / span) * 100f).toInt().coerceIn(0, 100) else null
            }
            elements.add(
                UiElement(
                    id = id,
                    parentId = parentId,
                    className = node.className?.toString().orEmpty(),
                    viewId = node.viewIdResourceName,
                    text = text,
                    desc = desc,
                    clickable = node.isClickable,
                    scrollable = scrollable,
                    password = isPassword,
                    visible = node.isVisibleToUser,
                    bounds = Rect4(rect.left, rect.top, rect.right, rect.bottom),
                    canScrollForward = canForward,
                    canScrollBackward = canBackward,
                    checked = if (node.isCheckable) node.isChecked else null,
                    rangePercent = rangePercent,
                ),
            )
            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (elements.size >= MAX_ELEMENTS) {
                    truncated = true
                    break
                }
                val child = node.getChild(i) ?: continue
                try {
                    walk(child, id, depth + 1)
                } finally {
                    recycle(child)
                }
            }
        }

        try {
            walk(root, parentId = null, depth = 0)
        } finally {
            recycle(root)
        }
        return ScreenSnapshot(
            packageName = pkg,
            elements = elements,
            takenAtMs = nowMs,
            truncated = truncated,
        )
    }

    fun buildInteraction(event: AccessibilityEvent): UiInteraction {
        val kind = if (event.eventType == AccessibilityEvent.TYPE_VIEW_SELECTED) {
            InteractionKind.SELECT
        } else {
            InteractionKind.CLICK
        }
        val source = event.source
        if (source != null) {
            val rect = Rect()
            return try {
                source.getBoundsInScreen(rect)
                val isPwd = source.isPassword
                UiInteraction(
                    kind = kind,
                    className = source.className?.toString().orEmpty(),
                    viewId = source.viewIdResourceName,
                    text = if (isPwd) null else source.text?.toString(),
                    desc = if (isPwd) null else source.contentDescription?.toString(),
                    bounds = Rect4(rect.left, rect.top, rect.right, rect.bottom),
                )
            } finally {
                recycle(source)
            }
        }
        val isPwd = event.isPassword
        return UiInteraction(
            kind = kind,
            className = event.className?.toString().orEmpty(),
            viewId = null,
            text = if (isPwd) null else event.text?.firstOrNull()?.toString(),
            desc = if (isPwd) null else event.contentDescription?.toString(),
            bounds = Rect4(0, 0, 0, 0),
        )
    }

    fun findSystemBackBounds(service: AccessibilityService): Rect4? {
        val allWindows = try {
            service.windows
        } catch (_: Exception) {
            return null
        }
        val rect = Rect()
        for (window in allWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            val root = window.root ?: continue
            try {
                val found = findBackNodeBounds(root, rect, depth = 0)
                if (found != null) return found
            } finally {
                recycle(root)
            }
        }
        return null
    }

    private fun activeAppRootNode(service: AccessibilityService, selfPackage: String): AccessibilityNodeInfo? {
        val active = service.rootInActiveWindow
        val activePkg = active?.packageName?.toString()
        if (activePkg == selfPackage) return active
        val allWindows = try {
            service.windows
        } catch (_: Exception) {
            return active
        }
        val topAppWindow = allWindows
            .asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .filter { w ->
                val root = w.root ?: return@filter false
                val pkg = root.packageName?.toString()
                pkg != null && pkg != selfPackage && root.childCount > 0
            }
            .maxByOrNull { it.layer }
        return topAppWindow?.root ?: active
    }

    private fun findBackNodeBounds(node: AccessibilityNodeInfo, rect: Rect, depth: Int): Rect4? {
        if (depth >= 12) return null
        val viewId = node.viewIdResourceName.orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val isBack = viewId.endsWith(":id/back") ||
            desc.equals("Back", ignoreCase = true) ||
            desc == "वापस जाएँ"
        if (isBack && node.isVisibleToUser) {
            node.getBoundsInScreen(rect)
            val r = Rect4(rect.left, rect.top, rect.right, rect.bottom)
            if (!r.isEmpty) return r
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                val found = findBackNodeBounds(child, rect, depth + 1)
                if (found != null) return found
            } finally {
                recycle(child)
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) = node.recycle()
}
