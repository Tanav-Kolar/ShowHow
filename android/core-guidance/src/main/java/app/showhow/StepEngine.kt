package app.showhow

/**
 * Runs a guided session against any [StepSource] (such as [PlannerSource]).
 * Pure Kotlin — no Android types, fully JVM-testable.
 */
class StepEngine(
    flowId: String,
    private val source: StepSource,
) {
    var session: SessionState = SessionState(flowId = flowId)
        private set

    var lastSnapshot: ScreenSnapshot? = null
        private set

    var lastDecision: StepDecision? = null
        private set

    var isActive: Boolean = true
        private set

    fun onSnapshot(screen: ScreenSnapshot): StepDecision {
        if (!isActive) return StepDecision.Done
        lastSnapshot = screen
        val decision = source.next(session, screen)
        session = source.updateSession(session, decision)
        lastDecision = decision
        if (decision is StepDecision.Done || (decision is StepDecision.Say && decision.endsSession)) {
            isActive = false
        }
        return decision
    }

    fun onInteraction(interaction: UiInteraction): StepDecision? {
        if (!isActive) return null
        val screen = lastSnapshot ?: return null
        val decision = source.onInteraction(session, screen, interaction) ?: return null
        session = source.updateSession(session, decision)
        lastDecision = decision
        if (decision is StepDecision.Done || (decision is StepDecision.Say && decision.endsSession)) {
            isActive = false
        }
        return decision
    }

    fun completeManually(): StepDecision.Done {
        isActive = false
        lastDecision = StepDecision.Done
        return StepDecision.Done
    }

    fun stop() {
        isActive = false
    }
}
