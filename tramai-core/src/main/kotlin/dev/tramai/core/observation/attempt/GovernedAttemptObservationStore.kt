package dev.tramai.core.observation.attempt

import dev.tramai.core.identity.GovernedRunIdentity

/** An attempt store that captures and queries the full governed run identity atomically. */
interface GovernedAttemptObservationStore : StepAttributedAttemptObservationStore {
    fun appendGoverned(
        observation: ModelAttemptObservation,
        stepExecutionId: String?,
        identity: GovernedRunIdentity,
    ): AttemptAppendOutcome

    /** Unscoped legacy attempts are never included in this query. */
    fun findByGovernedRun(identity: GovernedRunIdentity): AttemptHistory
}
