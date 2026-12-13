package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.approval.ApprovalContinuationStore
import dev.tramai.core.approval.ApprovalStore
import dev.tramai.core.observation.attempt.AttemptObservationStore
import dev.tramai.core.observation.attempt.InMemoryTracePayloadStore
import dev.tramai.core.observation.attempt.TracePayloadStore
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import dev.tramai.core.time.defaultRuntimeClock
import dev.tramai.orchestration.InMemoryWorkflowCheckpointStore
import dev.tramai.orchestration.WorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowCheckpointStore
import dev.tramai.orchestration.WorkflowObserver
import dev.tramai.orchestration.WorkflowTraceRecordingObserver
import dev.tramai.security.audit.AuditStore
import dev.tramai.security.governance.query.GovernanceQueryService
import dev.tramai.security.reconstruction.EvidenceBackedReconstructor
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.spring.sovereign.ops.ApprovalDecisionControlPlane
import dev.tramai.spring.sovereign.ops.ApprovalResumeControlPlane
import dev.tramai.spring.sovereign.ops.WorkflowCancellationControlPlane
import dev.tramai.spring.sovereign.ops.inbox.ApprovalInboxQueryService
import dev.tramai.spring.sovereign.ops.rest.security.OperatorSecurityProperties
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import javax.sql.DataSource

/**
 * Spring Boot auto-configuration for the Preview REST approval control plane
 * and approval inbox endpoints.
 *
 * Creates:
 * - [ApprovalControlPlaneController] when `rest-control-plane-enabled=true`
 *   and required service-level beans are present
 * - [ApprovalInboxController] when `rest-control-plane-enabled=true`
 *   and an [ApprovalInboxQueryService] bean is present
 *
 * Disabled by default, and **fail-closed when enabled without the operator security boundary**: a
 * reachable approve/deny endpoint with authentication and authorization switched off is the privilege
 * escalation 0.7.6e exists to remove, so that combination fails startup with a named reason instead of
 * serving requests. Enabling mutations without this controller is unaffected — infrastructure-only
 * deployments keep starting.
 */
@AutoConfiguration(
    afterName = ["dev.tramai.spring.sovereign.persistence.jdbc.SovereignJdbcPersistenceAutoConfiguration"],
)
@ConditionalOnClass(name = ["org.springframework.web.bind.annotation.RestController"])
@EnableConfigurationProperties(OperatorSecurityProperties::class)
@ConditionalOnProperty(
    prefix = "tramai.sovereign.ops",
    name = ["rest-control-plane-enabled"],
    havingValue = "true",
)
class ApprovalControlPlaneRestAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ApprovalControlPlaneController::class)
    fun approvalControlPlaneController(
        decisionControlPlaneProvider: ObjectProvider<ApprovalDecisionControlPlane>,
        resumeControlPlane: ApprovalResumeControlPlane,
        approvalStoreProvider: ObjectProvider<ApprovalStore>,
        approvalContinuationStoreProvider: ObjectProvider<ApprovalContinuationStore>,
        operatorSecurity: OperatorSecurityProperties,
    ): ApprovalControlPlaneController {
        // Startup matrix, in the order the failure must be reported: authentication first, because a
        // missing policy is a configuration gap while a missing boundary is an open door.
        // takeIf matters: a raw `false` is a non-null value, which would sail through a null check and leave
        // the gate a no-op. The disabled case must reach the helper as absence.
        requireConfiguration(
            operatorSecurity.enabled.takeIf { it },
            "tramai-rest-control-plane-requires-operator-security",
        )
        val decisionControlPlane =
            requireConfiguration(
                decisionControlPlaneProvider.ifAvailable,
                "tramai-rest-control-plane-requires-approval-policy",
            )
        val approvalStore =
            requireConfiguration(
                approvalStoreProvider.ifAvailable,
                "tramai-sovereign-approval-rest-missing-approval-store",
            )
        val approvalContinuationStore =
            requireConfiguration(
                approvalContinuationStoreProvider.ifAvailable,
                "tramai-sovereign-approval-rest-missing-continuation-store",
            )
        return ApprovalControlPlaneController(
            decisionControlPlane = decisionControlPlane,
            resumeControlPlane = resumeControlPlane,
            approvalStore = approvalStore,
            approvalContinuationStore = approvalContinuationStore,
        )
    }

    @Bean
    @ConditionalOnMissingBean(GovernanceInspectionRestController::class)
    @ConditionalOnClass(name = ["dev.tramai.controlplane.WorkloadControlPlaneQueries"])
    fun governanceInspectionRestController(
        governanceQueries: ObjectProvider<GovernanceQueryService>,
        timelineQueries: ObjectProvider<SemanticTimelineQuery>,
        reconstructors: ObjectProvider<EvidenceBackedReconstructor>,
        workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
        operatorSecurity: OperatorSecurityProperties,
    ): GovernanceInspectionRestController {
        requireConfiguration(
            operatorSecurity.enabled.takeIf { it },
            "tramai-rest-control-plane-requires-operator-security",
        )
        return GovernanceInspectionRestController(governanceQueries, timelineQueries, reconstructors, workloadQueries)
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowCancellationControlPlaneController::class)
    @ConditionalOnBean(WorkflowCancellationControlPlane::class)
    fun workflowCancellationControlPlaneController(
        controlPlane: WorkflowCancellationControlPlane,
        operatorSecurity: OperatorSecurityProperties,
    ): WorkflowCancellationControlPlaneController {
        requireConfiguration(
            operatorSecurity.enabled.takeIf { it },
            "tramai-rest-control-plane-requires-operator-security",
        )
        return WorkflowCancellationControlPlaneController(controlPlane)
    }

    /**
     * Fails startup with a named reason instead of letting a missing collaborator surface as a Spring
     * no-such-bean message that names neither the configuration key nor why it matters.
     */
    private fun <T : Any> requireConfiguration(
        value: T?,
        reason: String,
    ): T =
        value ?: throw IllegalStateException(
            "$reason: see tramai.sovereign.ops.rest-control-plane-enabled and " +
                "tramai.sovereign.ops.security.enabled; an approval endpoint cannot be published without both the " +
                "operator security boundary and an active approval policy",
        )

    @Bean
    @ConditionalOnMissingBean(ApprovalInboxController::class)
    @ConditionalOnBean(ApprovalInboxQueryService::class)
    fun approvalInboxController(queryService: ApprovalInboxQueryService): ApprovalInboxController {
        val controller = ApprovalInboxController(queryService)
        return controller
    }

    @Bean
    @ConditionalOnMissingBean(ApprovalReviewerUiController::class)
    @ConditionalOnBean(ApprovalInboxQueryService::class, ApprovalDecisionControlPlane::class)
    @ConditionalOnProperty(
        prefix = "tramai.sovereign.ops",
        name = ["reviewer-ui-enabled"],
        havingValue = "true",
    )
    fun approvalReviewerUiController(): ApprovalReviewerUiController = ApprovalReviewerUiController()

    @Configuration(proxyBeanMethods = false)
    class TraceObservabilityAutoConfiguration {
        @Bean
        @ConditionalOnMissingBean(GovernanceQueryService::class)
        @ConditionalOnBean(AuditStore::class)
        fun governanceQueryService(
            dataSourceProvider: ObjectProvider<DataSource>,
            auditStore: AuditStore,
            workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
        ): GovernanceQueryService {
            val ds = dataSourceProvider.ifAvailable
            val queries = workloadQueries.ifAvailable
            return if (ds != null) {
                GovernanceQueryService.jdbc(ds, queries, auditStore)
            } else {
                GovernanceQueryService.fromAuditStore(auditStore, queries)
            }
        }

        @Bean
        @ConditionalOnMissingBean(SemanticTimelineQuery::class)
        @ConditionalOnBean(AttemptObservationStore::class)
        fun semanticTimelineQuery(
            attemptStore: AttemptObservationStore,
            governanceQueryService: ObjectProvider<GovernanceQueryService>,
        ): SemanticTimelineQuery =
            SemanticTimelineQuery.of(
                attempts = attemptStore,
                governance = governanceQueryService.ifAvailable,
            )

        @Bean
        @ConditionalOnMissingBean(TraceSpanProjectionController::class)
        internal fun traceSpanProjectionController(
            inspectionController: GovernanceInspectionRestController,
            timelineQueries: ObjectProvider<SemanticTimelineQuery>,
            workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
            stepEventStores: ObjectProvider<WorkflowTraceEventStore>,
            attemptStores: ObjectProvider<AttemptObservationStore>,
        ): TraceSpanProjectionController =
            TraceSpanProjectionController(
                inspectionController = inspectionController,
                timelineQueries = timelineQueries,
                workloadQueries = workloadQueries,
                stepEventStores = stepEventStores,
                attemptStores = attemptStores,
            )

        @Bean
        @ConditionalOnMissingBean(TracePayloadController::class)
        internal fun tracePayloadController(
            inspectionController: GovernanceInspectionRestController,
            payloadStores: ObjectProvider<TracePayloadStore>,
            workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
            disclosurePolicies: ObjectProvider<TracePayloadDisclosurePolicy>,
            @org.springframework.beans.factory.annotation.Value("\${tramai.sovereign.ops.trace-payloads.enabled:false}")
            enabled: Boolean,
        ): TracePayloadController =
            TracePayloadController(
                inspectionController,
                payloadStores,
                workloadQueries,
                enabled,
                disclosurePolicies,
            )

        @Bean
        @ConditionalOnMissingBean(TracePayloadStore::class)
        @ConditionalOnProperty(
            prefix = "tramai.sovereign.ops.trace-payloads",
            name = ["enabled"],
            havingValue = "true",
        )
        fun inMemoryTracePayloadStore(): TracePayloadStore = InMemoryTracePayloadStore()
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(WorkflowCheckpointStore::class)
    class OrchestrationObservabilityAutoConfiguration {
        @Bean
        @ConditionalOnMissingBean(WorkflowCheckpointStore::class)
        fun inMemoryWorkflowCheckpointStore(): InMemoryWorkflowCheckpointStore = InMemoryWorkflowCheckpointStore()

        fun workflowCheckpointCatalog(store: WorkflowCheckpointStore): WorkflowCheckpointCatalog =
            requireNotNull(store as? WorkflowCheckpointCatalog) {
                "checkpoint store does not implement WorkflowCheckpointCatalog"
            }

        @Bean
        @ConditionalOnMissingBean(WorkflowObserver::class)
        @ConditionalOnBean(WorkflowTraceEventStore::class)
        @OptIn(ExperimentalTramaiInternalApi::class)
        fun workflowTraceRecordingObserver(
            store: WorkflowTraceEventStore,
            clock: ObjectProvider<Clock>,
        ): WorkflowObserver =
            WorkflowTraceRecordingObserver(
                store = store,
                clock = clock.getIfAvailable { defaultRuntimeClock() },
            )

        @Bean
        @ConditionalOnMissingBean(RunExplorerRestController::class)
        internal fun runExplorerRestController(
            checkpointCatalogs: ObjectProvider<WorkflowCheckpointCatalog>,
            workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
            stepEventStores: ObjectProvider<WorkflowTraceEventStore>,
            checkpointStores: ObjectProvider<WorkflowCheckpointStore>,
        ): RunExplorerRestController =
            RunExplorerRestController(
                checkpointCatalogs = checkpointCatalogs,
                workloadQueries = workloadQueries,
                stepEventStores = stepEventStores,
                checkpointStores = checkpointStores,
            )
    }
}
