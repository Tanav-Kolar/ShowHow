package app.showhow.sanitizer

import kotlinx.serialization.Serializable

sealed interface SanitizeResult {
    /** [localMap] maps payload element number `n` -> [app.showhow.UiElement.id]; stays on-device and is never serialized. */
    data class Ok(val payload: SanitizedScreen, val localMap: Map<Int, Int>) : SanitizeResult
    data class Blocked(val reason: String) : SanitizeResult
}

@Serializable
data class SanitizedScreen(
    val app: String,
    val elements: List<SanitizedElement>,
    val truncated: Boolean,
)

@Serializable
data class SanitizedElement(
    val n: Int,
    val role: String,
    val label: String,
    val checked: Boolean? = null,
)
