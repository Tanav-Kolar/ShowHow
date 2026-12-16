package app.showhow

import kotlinx.serialization.Serializable

/** Plain integer rectangle (no android.graphics.Rect) so all engine and sanitizer code is JVM-testable. */
@Serializable
data class Rect4(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = right <= left || bottom <= top

    fun contains(other: Rect4): Boolean =
        !isEmpty && !other.isEmpty &&
            other.left >= left && other.top >= top &&
            other.right <= right && other.bottom <= bottom
}

@Serializable
data class UiElement(
    val id: Int,
    val parentId: Int?,
    val className: String,
    val viewId: String?,
    val text: String?,
    val desc: String?,
    val clickable: Boolean,
    val scrollable: Boolean,
    val password: Boolean,
    val visible: Boolean,
    val bounds: Rect4,
    val canScrollForward: Boolean = false,
    val canScrollBackward: Boolean = false,
    val checked: Boolean? = null,
    val rangePercent: Int? = null,
)

/**
 * In-memory, immutable copy of a settled Android accessibility tree.
 * Never persisted to disk; password nodes have text and desc nulled at copy time.
 */
@Serializable
data class ScreenSnapshot(
    val packageName: String,
    val elements: List<UiElement>,
    val takenAtMs: Long,
    val truncated: Boolean = false,
) {
    fun elementById(id: Int): UiElement? = elements.getOrNull(id)?.takeIf { it.id == id }
        ?: elements.firstOrNull { it.id == id }
}

@Serializable
data class ElementMatcher(
    val viewId: String? = null,
    val textAny: List<String>? = null,
    val descAny: List<String>? = null,
    val textContains: String? = null,
    val className: String? = null,
    val index: Int? = null,
)

/** Pure-Kotlin element matcher and clickable-ancestor resolver. */
object Matcher {
    private const val MAX_ANCESTOR_HOPS = 48

    fun matchesElement(element: UiElement, matcher: ElementMatcher): Boolean {
        if (matcher.viewId != null && element.viewId != matcher.viewId) return false
        if (matcher.className != null && element.className != matcher.className) return false
        if (matcher.textContains != null) {
            val t = element.text ?: return false
            if (!t.contains(matcher.textContains, ignoreCase = true)) return false
        }
        val hasTextAny = !matcher.textAny.isNullOrEmpty()
        val hasDescAny = !matcher.descAny.isNullOrEmpty()
        if (hasTextAny && hasDescAny) {
            val textOk = matchesAnyExact(element.text, matcher.textAny!!)
            val descOk = matchesAnyExact(element.desc, matcher.descAny!!)
            if (!textOk && !descOk) return false
        } else if (hasTextAny) {
            if (!matchesAnyExact(element.text, matcher.textAny!!)) return false
        } else if (hasDescAny) {
            if (!matchesAnyExact(element.desc, matcher.descAny!!)) return false
        }
        return true
    }

    /** Returns the first visible matching element (or the Nth if [ElementMatcher.index] is set). */
    fun findMatch(snapshot: ScreenSnapshot, matcher: ElementMatcher): UiElement? {
        val visibleMatches = snapshot.elements.filter { it.visible && matchesElement(it, matcher) }
        val idx = matcher.index ?: 0
        return visibleMatches.getOrNull(idx)
    }

    /**
     * If the matched element is not clickable, walk up [UiElement.parentId] to the nearest
     * clickable ancestor (e.g. a Settings row container wrapping a non-clickable TextView).
     */
    fun resolveRingTarget(snapshot: ScreenSnapshot, matched: UiElement): UiElement {
        if (matched.clickable) return matched
        var cursor: UiElement? = matched
        var hops = 0
        while (cursor?.parentId != null && hops < MAX_ANCESTOR_HOPS) {
            val parent = snapshot.elementById(cursor.parentId!!) ?: break
            if (parent.clickable) return parent
            cursor = parent
            hops++
        }
        return matched
    }

    fun findRingTarget(snapshot: ScreenSnapshot, matcher: ElementMatcher): UiElement? {
        val matched = findMatch(snapshot, matcher) ?: return null
        return resolveRingTarget(snapshot, matched)
    }

    private fun matchesAnyExact(value: String?, candidates: List<String>): Boolean {
        val trimmed = value?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        return candidates.any { it.trim().equals(trimmed, ignoreCase = true) }
    }
}
