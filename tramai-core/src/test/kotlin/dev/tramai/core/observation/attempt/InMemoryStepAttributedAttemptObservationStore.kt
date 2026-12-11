package dev.tramai.core.observation.attempt

/** Test adapter for proving optional step attribution independently from the production in-memory store. */
internal class InMemoryStepAttributedAttemptObservationStore : StepAttributedAttemptObservationStore {
    private val attempts = InMemoryAttemptObservationStore()
    private val stepExecutionIds = mutableMapOf<Pair<String, Int>, String>()

    override fun append(observation: ModelAttemptObservation): AttemptAppendOutcome = attempts.append(observation)

    override fun appendAttributed(
        observation: ModelAttemptObservation,
        stepExecutionId: String?,
    ): AttemptAppendOutcome {
        val outcome = attempts.append(observation)
        if (outcome == AttemptAppendOutcome.RECORDED) {
            stepExecutionId
                ?.takeIf(String::isNotBlank)
                ?.let { stepExecutionIds[observation.invocationId to observation.attempt] = it }
        }
        return outcome
    }

    override fun findStepExecutionId(
        invocationId: String,
        attempt: Int,
    ): String? = stepExecutionIds[invocationId to attempt]

    override fun findByWorkflowRun(workflowRunId: String): AttemptHistory = attempts.findByWorkflowRun(workflowRunId)

    override fun findByInvocation(invocationId: String): AttemptHistory = attempts.findByInvocation(invocationId)
}
