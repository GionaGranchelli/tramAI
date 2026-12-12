package dev.tramai.core.observation.attempt

/**
 * Optional extension for stores that retain the workflow step that initiated an attempt.
 *
 * Attribution is observation metadata, not workflow or governance authority. Implementations keep
 * the first association for `(invocationId, attempt)` just as they keep the first attempt record.
 */
public interface StepAttributedAttemptObservationStore : AttemptObservationStore {
    /** Stores the attempt and its optional concrete step execution identity atomically. */
    public fun appendAttributed(
        observation: ModelAttemptObservation,
        stepExecutionId: String?,
    ): AttemptAppendOutcome

    /** Returns the retained step execution identity, or `null` when it was unavailable. */
    public fun findStepExecutionId(
        invocationId: String,
        attempt: Int,
    ): String?
}
