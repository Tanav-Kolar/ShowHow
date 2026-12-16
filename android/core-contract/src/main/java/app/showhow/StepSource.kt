package app.showhow

import kotlinx.serialization.Serializable

@Serializable
data class Hint(
    val hi: String,
    val en: String,
    val ta: String? = null,
    val te: String? = null,
    val kn: String? = null,
    val ml: String? = null,
    val bn: String? = null,
    val mr: String? = null,
    val gu: String? = null,
    val pa: String? = null,
    val or: String? = null,
)

/** Immutable state of an active guided session. */
data class SessionState(
    val flowId: String,
    val stepIndex: Int = 0,
    val history: List<String> = emptyList(),
)

@Serializable
enum class InteractionKind {
    CLICK,
    SELECT,
}

/** Pure-Kotlin representation of an explicit user interaction. */
@Serializable
data class UiInteraction(
    val kind: InteractionKind,
    val className: String,
    val viewId: String?,
    val text: String?,
    val desc: String?,
    val bounds: Rect4,
)

/**
 * Seam between [StepEngine] and runtime step providers (such as [PlannerSource]).
 */
interface StepSource {
    /** Called on every settled snapshot while a session runs. Pure: no Android types. */
    fun next(session: SessionState, screen: ScreenSnapshot): StepDecision

    /** Optional hook for explicit user interactions (e.g. last step with `completeOn: "interaction"`). */
    fun onInteraction(session: SessionState, screen: ScreenSnapshot, interaction: UiInteraction): StepDecision? = null

    /** Returns the updated immutable [SessionState] after [decision]. */
    fun updateSession(session: SessionState, decision: StepDecision): SessionState = when (decision) {
        is StepDecision.Show -> session.copy(history = (session.history + decision.stepId).takeLast(20))
        else -> session
    }
}

sealed interface StepDecision {
    data class Show(
        val stepId: String,
        val targetElementId: Int,
        val hint: Hint,
        val isLast: Boolean,
        val hintSlow: Hint? = null,
        val wrongTapHint: Hint? = null,
    ) : StepDecision
    data class NotFound(
        val stepId: String,
        val hint: Hint?,
        val canScroll: Boolean,
        val preserveRing: Boolean = false,
    ) : StepDecision
    data class Say(val hint: Hint, val endsSession: Boolean) : StepDecision
    data object OffPath : StepDecision
    data object Blocked : StepDecision
    data object Done : StepDecision
}
