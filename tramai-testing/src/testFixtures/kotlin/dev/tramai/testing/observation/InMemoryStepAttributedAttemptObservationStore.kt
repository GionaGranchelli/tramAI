package dev.tramai.testing.observation

import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.observation.attempt.AttemptAppendOutcome
import dev.tramai.core.observation.attempt.AttemptHistory
import dev.tramai.core.observation.attempt.GovernedAttemptObservationStore
import dev.tramai.core.observation.attempt.InMemoryAttemptObservationStore
import dev.tramai.core.observation.attempt.ModelAttemptObservation

/** Test fixture for paths that need an in-memory store with optional workflow-step attribution. */
public class InMemoryStepAttributedAttemptObservationStore : GovernedAttemptObservationStore {
    private val attempts = InMemoryAttemptObservationStore()

    override fun append(observation: ModelAttemptObservation): AttemptAppendOutcome = attempts.append(observation)

    override fun appendAttributed(
        observation: ModelAttemptObservation,
        stepExecutionId: String?,
    ): AttemptAppendOutcome = attempts.appendAttributed(observation, stepExecutionId)

    override fun appendGoverned(
        observation: ModelAttemptObservation,
        stepExecutionId: String?,
        identity: GovernedRunIdentity,
    ): AttemptAppendOutcome = attempts.appendGoverned(observation, stepExecutionId, identity)

    override fun findStepExecutionId(
        invocationId: String,
        attempt: Int,
    ): String? = attempts.findStepExecutionId(invocationId, attempt)

    override fun findByGovernedRun(identity: GovernedRunIdentity): AttemptHistory = attempts.findByGovernedRun(identity)

    override fun findByWorkflowRun(workflowRunId: String): AttemptHistory = attempts.findByWorkflowRun(workflowRunId)

    override fun findByInvocation(invocationId: String): AttemptHistory = attempts.findByInvocation(invocationId)
}
