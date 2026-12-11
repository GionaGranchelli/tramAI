package dev.tramai.security.governance

import dev.tramai.controlplane.ClassifiedRead
import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.time.defaultRuntimeClock
import dev.tramai.security.audit.AuditEvent
import dev.tramai.security.audit.AuditStore
import java.time.Clock

internal object AbsentWorkloadControlPlaneQueries : WorkloadControlPlaneQueries {
    override suspend fun authoritative(
        workloadId: WorkloadId,
        environmentId: EnvironmentId,
        deploymentId: DeploymentId,
    ): ClassifiedRead? = null

    override suspend fun projection(
        workloadId: WorkloadId,
        environmentId: EnvironmentId,
        deploymentId: DeploymentId,
    ): ClassifiedRead? = null
}

internal class InMemoryGovernanceProjectionStore
    @OptIn(ExperimentalTramaiInternalApi::class)
    constructor(
        private val clock: Clock = defaultRuntimeClock(),
    ) : GovernanceProjectionStore {
        private var entry: StoredGovernanceProjection? = null

        override suspend fun load(identity: ProjectionIdentity) = entry?.takeIf { it.identity == identity }

        override suspend fun publish(snapshot: GovernanceProjectionSnapshot): MaterializationOutcome {
            check(entry == null) { "A request-local projection may only be published once" }
            entry = StoredGovernanceProjection(snapshot, clock.instant())
            return MaterializationOutcome.PUBLISHED
        }
    }

internal class AuditBackedGovernanceProjectionReadModel(
    private val auditStore: AuditStore,
    private val controlPlaneQueries: WorkloadControlPlaneQueries? = null,
) : GovernanceProjectionReadModel {
    override suspend fun load(identity: ProjectionIdentity): StoredGovernanceProjection? =
        identity.workflowRunId?.let { runId -> loadForRun(identity, runId) }

    private suspend fun loadForRun(
        identity: ProjectionIdentity,
        runId: String,
    ): StoredGovernanceProjection? {
        val queries = controlPlaneQueries ?: AbsentWorkloadControlPlaneQueries
        val audit = auditStore.latestEvent(runId) ?: return null
        val metadata = audit.metadata
        return if (auditMatchesProjectionIdentity(audit, identity, runId, metadata)) {
            materializeProjection(identity, metadata, queries)
        } else {
            null
        }
    }

    private fun auditMatchesProjectionIdentity(
        audit: AuditEvent,
        identity: ProjectionIdentity,
        runId: String,
        metadata: Map<String, String>,
    ): Boolean {
        val expected =
            mapOf(
                "identity.workloadId" to identity.workloadId,
                "identity.environmentId" to identity.environmentId,
                "identity.deploymentId" to identity.deploymentId,
            )
        return audit.workflowRunId == runId &&
            expected.all { (key, value) -> metadata[key] == value } &&
            !metadata["identity.configurationId"].isNullOrBlank() &&
            !metadata["identity.configurationVersion"].isNullOrBlank()
    }

    private suspend fun materializeProjection(
        identity: ProjectionIdentity,
        metadata: Map<String, String>,
        queries: WorkloadControlPlaneQueries,
    ): StoredGovernanceProjection? {
        val store = InMemoryGovernanceProjectionStore()
        val scopedAudit = ScopedAuditStore(auditStore, identity, metadata)
        val materializer =
            GovernanceProjectionMaterializer(
                reader =
                    GovernanceProjectionReader(
                        queries = queries,
                        facts = AuditBackedGovernanceDecisionFactSource(scopedAudit),
                    ),
                store = store,
            )
        val scope =
            WorkloadDeploymentIdentity(
                workloadId = WorkloadId(identity.workloadId),
                configuration =
                    WorkloadConfigurationIdentity(
                        ConfigurationId(metadata.getValue("identity.configurationId")),
                        ConfigurationVersion(metadata.getValue("identity.configurationVersion")),
                    ),
                environmentId = EnvironmentId(identity.environmentId),
                deploymentId = DeploymentId(identity.deploymentId),
            )
        materializer.materialize(identity = identity, scope = scope)
        return store.load(identity)
    }
}

private class ScopedAuditStore(
    private val delegate: AuditStore,
    private val identity: ProjectionIdentity,
    private val expected: Map<String, String>,
) : AuditStore {
    private fun validate(event: AuditEvent): AuditEvent {
        val matches =
            event.workflowRunId == identity.workflowRunId &&
                listOf(
                    "identity.workloadId",
                    "identity.configurationId",
                    "identity.configurationVersion",
                    "identity.environmentId",
                    "identity.deploymentId",
                ).all { key -> !expected[key].isNullOrBlank() && event.metadata[key] == expected[key] }
        if (!matches) throw ProjectionCorruptionException("Audit event does not match the requested run identity")
        return event
    }

    override suspend fun appendNext(
        auditStreamId: String,
        eventFactory: (AuditEvent?) -> AuditEvent,
    ): AuditEvent = error("Scoped governance reads cannot append audit events")

    override suspend fun readStream(auditStreamId: String) = delegate.readStream(auditStreamId).map(::validate)

    override suspend fun readStreamPage(
        auditStreamId: String,
        afterSequenceNumber: Long?,
        limit: Int,
    ): List<AuditEvent> = delegate.readStreamPage(auditStreamId, afterSequenceNumber, limit).map(::validate)

    override suspend fun latestEvent(auditStreamId: String) = delegate.latestEvent(auditStreamId)?.let(::validate)
}
