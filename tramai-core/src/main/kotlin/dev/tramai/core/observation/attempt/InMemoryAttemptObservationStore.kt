package dev.tramai.core.observation.attempt

import dev.tramai.core.identity.GovernedRunIdentity

/**
 * In-memory [AttemptObservationStore] for tests and single-process use.
 *
 * Idempotency is keyed exactly as the durable implementation keys it — `(invocationId, attempt)` —
 * so a test that passes here exercises the same uniqueness rule the database enforces.
 */
class InMemoryAttemptObservationStore :
    AttemptObservationStore,
    GovernedAttemptObservationStore {
    private val attempts = LinkedHashMap<Pair<String, Int>, ModelAttemptObservation>()
    private val scopes = mutableMapOf<Pair<String, Int>, GovernedRunIdentity>()
    private val steps = mutableMapOf<Pair<String, Int>, String>()

    override fun appendAttributed(
        observation: ModelAttemptObservation,
        stepExecutionId: String?,
    ): AttemptAppendOutcome =
        synchronized(attempts) {
            val result = append(observation)
            if (result == AttemptAppendOutcome.RECORDED && stepExecutionId != null) {
                steps[observation.invocationId to observation.attempt] = stepExecutionId
            }
            result
        }

    override fun appendGoverned(
        observation: ModelAttemptObservation,
        stepExecutionId: String?,
        identity: GovernedRunIdentity,
    ): AttemptAppendOutcome =
        synchronized(attempts) {
            require(observation.workflowRunId == identity.runId.value) { "attempt-run-identity-mismatch" }
            val result = appendAttributed(observation, stepExecutionId)
            if (result == AttemptAppendOutcome.RECORDED) {
                scopes[observation.invocationId to observation.attempt] = identity
            }
            result
        }

    override fun findStepExecutionId(
        invocationId: String,
        attempt: Int,
    ): String? = synchronized(attempts) { steps[invocationId to attempt] }

    override fun findByGovernedRun(identity: GovernedRunIdentity): AttemptHistory =
        synchronized(attempts) {
            AttemptHistory.Available(
                attempts
                    .filter { (key, _) -> scopes[key] == identity }
                    .values
                    .sortedWith(compareBy({ it.startedAt }, { it.attempt })),
            )
        }

    override fun append(observation: ModelAttemptObservation): AttemptAppendOutcome =
        synchronized(attempts) {
            val key = observation.invocationId to observation.attempt
            if (attempts.containsKey(key)) {
                AttemptAppendOutcome.ALREADY_RECORDED
            } else {
                attempts[key] = observation
                AttemptAppendOutcome.RECORDED
            }
        }

    override fun findByWorkflowRun(workflowRunId: String): AttemptHistory =
        synchronized(attempts) {
            AttemptHistory.Available(
                attempts.values
                    .filter { it.workflowRunId == workflowRunId }
                    .sortedWith(compareBy({ it.startedAt }, { it.attempt })),
            )
        }

    override fun findByInvocation(invocationId: String): AttemptHistory =
        synchronized(attempts) {
            AttemptHistory.Available(
                attempts.values
                    .filter { it.invocationId == invocationId }
                    .sortedWith(compareBy({ it.startedAt }, { it.attempt })),
            )
        }

    /** Every attempt written so far, in write order. Test support: not part of the query contract. */
    fun all(): List<ModelAttemptObservation> = synchronized(attempts) { attempts.values.toList() }
}
