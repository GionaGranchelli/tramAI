package dev.tramai.orchestration

import java.util.UUID

/** Supplies opaque observation IDs; these IDs grant no admission or durable attempt authority. */
internal fun interface WorkflowObservationIdentitySource {
    fun newId(): String
}

internal object DefaultWorkflowObservationIdentitySource : WorkflowObservationIdentitySource {
    override fun newId(): String = UUID.randomUUID().toString()
}
