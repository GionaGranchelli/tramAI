package dev.tramai.spring.sovereign.ops.rest

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import dev.tramai.controlplane.ClassifiedRead
import dev.tramai.controlplane.QueryConsistency
import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.controlplane.WorkloadExposure
import dev.tramai.controlplane.WorkloadLifecycleState
import dev.tramai.controlplane.WorkloadStateVersion
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.identity.WorkloadMetadata
import dev.tramai.core.observation.attempt.InMemoryAttemptObservationStore
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.operator.OperatorPrincipal
import dev.tramai.security.governance.query.FactAuthority
import dev.tramai.security.governance.query.FactFreshness
import dev.tramai.security.governance.query.GovernanceCurrencyAssessment
import dev.tramai.security.governance.query.GovernanceFactSummary
import dev.tramai.security.governance.query.GovernanceProjectionIdentity
import dev.tramai.security.governance.query.GovernanceProjectionView
import dev.tramai.security.governance.query.GovernanceQueryRequest
import dev.tramai.security.governance.query.GovernanceQueryResult
import dev.tramai.security.governance.query.GovernanceQueryService
import dev.tramai.security.governance.query.GovernanceSourceProvenance
import dev.tramai.security.governance.query.ReadConsistency
import dev.tramai.security.governance.query.SourceCurrency
import dev.tramai.security.reconstruction.EvidenceBackedReconstructor
import dev.tramai.security.reconstruction.HistoricalConfigurationReference
import dev.tramai.security.reconstruction.HistoricalConfigurationSource
import dev.tramai.security.timeline.AttemptHistoryState
import dev.tramai.security.timeline.CorrelationEvidence
import dev.tramai.security.timeline.GovernanceSection
import dev.tramai.security.timeline.GovernedSemanticTimelineQuery
import dev.tramai.security.timeline.SemanticTimeline
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.security.timeline.TimelineRequest
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class GovernanceInspectionControllerTest {
    private val objectMapper =
        ObjectMapper().registerModule(JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
    private val requestPath = "/tramai/sovereign/governance/runs/run-1"
    private val scopeParams =
        mapOf(
            "workloadId" to "claims",
            "environmentId" to "production",
            "deploymentId" to "amsterdam-1",
            "configurationId" to "claims-prod",
            "configurationVersion" to "17",
        )

    @Test
    fun `found governed run serializes the safe projection through the HTTP adapter`() {
        val invocationCount = AtomicInteger()
        val captured = AtomicReference<GovernanceQueryRequest>()
        val controller =
            controller(
                GovernanceQueryService { request ->
                    invocationCount.incrementAndGet()
                    captured.set(request)
                    GovernanceQueryResult.Found(projection())
                },
            )

        val response =
            mvc(controller)
                .perform(scopedRequest())
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("FOUND"))
                .andExpect(jsonPath("$.workflowRunId").value("run-1"))
                .andExpect(jsonPath("$.projection.identity.workloadId").value("claims"))
                .andExpect(jsonPath("$.projection.identity.workflowRunId").value("run-1"))
                .andExpect(jsonPath("$.projection.formatVersion").value("governance-read-model.v1"))
                .andExpect(jsonPath("$.projection.configurationFingerprint").doesNotExist())
                .andReturn()

        val fixture = Files.readString(Path.of("../docs/roadmap/0.7.8/fixtures/governance-found.json"))
        assertThat(objectMapper.readTree(response.response.contentAsString)).isEqualTo(objectMapper.readTree(fixture))

        assertThat(captured.get()).isEqualTo(GovernanceQueryRequest("claims", "production", "amsterdam-1", "run-1"))
        assertThat(invocationCount.get()).isEqualTo(1)
    }

    @Test
    fun `missing inspection capability is denied before service invocation`() {
        val invocationCount = AtomicInteger()
        val controller =
            controller(
                GovernanceQueryService {
                    invocationCount.incrementAndGet()
                    GovernanceQueryResult.NotMaterialized
                },
            )

        mvc(controller, emptySet())
            .perform(scopedRequest())
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.status").value("UNAUTHORIZED"))
            .andExpect(jsonPath("$.message").value("missing-capability"))

        assertThat(invocationCount.get()).isZero()
    }

    @Test
    fun `invalid complete scope is rejected before service invocation`() {
        val invocationCount = AtomicInteger()
        val controller =
            controller(
                GovernanceQueryService {
                    invocationCount.incrementAndGet()
                    GovernanceQueryResult.NotMaterialized
                },
            )

        mvc(controller)
            .perform(scopedRequest(configurationVersion = " "))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("invalid-governance-query-scope"))

        assertThat(invocationCount.get()).isZero()
    }

    @Test
    fun `stored scope mismatch returns a sanitized conflict`() {
        val controller =
            controller(
                GovernanceQueryService {
                    GovernanceQueryResult.InvalidStoredProjection(
                        "stored governance projection identity does not match the requested scope: secret-other-scope",
                    )
                },
            )

        val response =
            mvc(controller)
                .perform(scopedRequest())
                .andExpect(status().isConflict)
                .andExpect(jsonPath("$.status").value("SCOPE_MISMATCH"))
                .andExpect(jsonPath("$.reasonCode").value("SCOPE_MISMATCH"))
                .andReturn()
                .response.contentAsString

        assertThat(response).doesNotContain("secret-other-scope", "claims-prod", "configurationFingerprint")
    }

    @Test
    fun `configuration mismatch against authoritative registration is denied before governance query`() {
        val invocationCount = AtomicInteger()
        val controller =
            controller(
                governanceService =
                    GovernanceQueryService {
                        invocationCount.incrementAndGet()
                        GovernanceQueryResult.NotMaterialized
                    },
                authoritativeConfigurationVersion = "18",
            )

        val response =
            mvc(controller)
                .perform(scopedRequest())
                .andExpect(status().isConflict)
                .andExpect(jsonPath("$.status").value("SCOPE_MISMATCH"))
                .andReturn()
                .response.contentAsString

        assertThat(response).doesNotContain("18", "claims-prod")
        assertThat(invocationCount.get()).isZero()
    }

    @Test
    fun `found semantic timeline serialization matches the shared fixture`() {
        val query =
            SemanticTimelineQuery { _ ->
                SemanticTimeline(
                    workflowRunId = "run-1",
                    history = AttemptHistoryState.UNINSTRUMENTED,
                    invocations = emptyList(),
                    usage = null,
                    governance = GovernanceSection.Snapshot(projection()),
                    correlation = CorrelationEvidence.NONE,
                )
            }
        val response =
            mvc(controller(timelineQuery = query))
                .perform(scopedRequest(path = "$requestPath/timeline"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("FOUND"))
                .andReturn()

        val fixture = Files.readString(Path.of("../docs/roadmap/0.7.8/fixtures/semantic-timeline.json"))
        assertThat(objectMapper.readTree(response.response.contentAsString)).isEqualTo(objectMapper.readTree(fixture))
    }

    @Test
    fun `timeline and reconstruction use only read collaborators`() {
        val reads = AtomicInteger()
        val externalEffects = AtomicInteger()
        val timelineQuery =
            governedTimelineQuery { request ->
                reads.incrementAndGet()
                assertThat(request.workflowRunId).isEqualTo("run-1")
                SemanticTimeline(
                    workflowRunId = "run-1",
                    history = AttemptHistoryState.UNINSTRUMENTED,
                    invocations = emptyList(),
                    usage = null,
                    governance = GovernanceSection.Snapshot(projection()),
                    correlation = CorrelationEvidence.NONE,
                )
            }
        val reconstruction =
            EvidenceBackedReconstructor(
                timelineQuery,
                HistoricalConfigurationSource { HistoricalConfigurationReference.NotRecorded },
            )
        val controller = controller(reconstructor = reconstruction)

        val response =
            mvc(controller)
                .perform(scopedRequest(path = "$requestPath/reconstruction"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("RECONSTRUCTED"))
                .andExpect(jsonPath("$.reconstruction.status").value("PARTIAL"))
                .andExpect(jsonPath("$.reconstruction.timeline.workflowRunId").value("run-1"))
                .andReturn()

        assertThat(reads.get()).isEqualTo(1)
        assertThat(externalEffects.get()).isZero()
    }

    @Test
    fun `reconstruction for one workload excludes another workloads attempts with the same run id`() {
        val attempts = InMemoryAttemptObservationStore()
        val workloadA = governedIdentity("claims", "production", "amsterdam-1", "claims-prod")
        val workloadB = governedIdentity("payroll", "production", "berlin-2", "payroll-prod")
        val attemptA = unrelatedObservation().copy(invocationId = "workload-a-invocation", providerId = "provider-a")
        val attemptB =
            unrelatedObservation().copy(
                invocationId = "workload-b-invocation",
                providerId = "secret-workload-b-provider",
            )
        attempts.appendGoverned(attemptA, null, workloadA)
        attempts.appendGoverned(attemptB, null, workloadB)
        val query =
            SemanticTimelineQuery.of(
                attempts,
                GovernanceQueryService { GovernanceQueryResult.Found(projection()) },
            )
        val reconstructor =
            EvidenceBackedReconstructor(
                query,
                HistoricalConfigurationSource {
                    HistoricalConfigurationReference.Recorded(policyVersion = "secret-unscoped-policy")
                },
            )

        val response =
            mvc(controller(timelineQuery = query, reconstructor = reconstructor))
                .perform(scopedRequest(path = "$requestPath/reconstruction"))
                .andExpect(status().isOk)
                .andExpect(
                    jsonPath("$.reconstruction.timeline.invocations[0].attempts[0].providerId")
                        .value("provider-a"),
                ).andReturn()
                .response.contentAsString

        assertThat(response)
            .contains("\"status\":\"UNAVAILABLE\"", "HISTORICAL_CONFIGURATION_SCOPE_UNAVAILABLE")
            .doesNotContain("secret-workload-b-provider", "secret-unscoped-policy")
    }

    private fun governedIdentity(
        workloadId: String,
        environmentId: String,
        deploymentId: String,
        configurationId: String,
    ) = GovernedRunIdentity(
        WorkloadDeploymentIdentity(
            WorkloadId(workloadId),
            WorkloadConfigurationIdentity(ConfigurationId(configurationId), ConfigurationVersion("17")),
            EnvironmentId(environmentId),
            DeploymentId(deploymentId),
        ),
        RunId("run-1"),
    )

    @Test
    fun `projection from an earlier registration version cannot be returned under current scope`() {
        val staleProjection =
            projection().copy(
                provenance = projection().provenance.copy(registrationVersion = 2L),
            )
        val governanceService = GovernanceQueryService { GovernanceQueryResult.Found(staleProjection) }
        val timelineQuery =
            governedTimelineQuery {
                SemanticTimeline(
                    workflowRunId = "run-1",
                    history = AttemptHistoryState.UNINSTRUMENTED,
                    invocations = emptyList(),
                    usage = null,
                    governance = GovernanceSection.Snapshot(staleProjection),
                    correlation = CorrelationEvidence.NONE,
                )
            }
        val reconstruction =
            EvidenceBackedReconstructor(
                timelineQuery,
                HistoricalConfigurationSource { HistoricalConfigurationReference.NotRecorded },
            )

        mvc(controller(governanceService = governanceService))
            .perform(scopedRequest())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.status").value("SCOPE_MISMATCH"))
            .andExpect(jsonPath("$.projection").doesNotExist())
        mvc(controller(timelineQuery = timelineQuery))
            .perform(scopedRequest(path = "$requestPath/timeline"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.status").value("SCOPE_MISMATCH"))
            .andExpect(jsonPath("$.timeline").doesNotExist())
        mvc(controller(timelineQuery = timelineQuery, reconstructor = reconstruction))
            .perform(scopedRequest(path = "$requestPath/reconstruction"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.status").value("SCOPE_MISMATCH"))
            .andExpect(jsonPath("$.reconstruction").doesNotExist())
    }

    @Test
    fun `timeline from another run is withheld even when governance snapshot matches`() {
        val governanceSections = listOf(GovernanceSection.Snapshot(projection()), GovernanceSection.NotMaterialized)
        for (section in governanceSections) {
            val query = SemanticTimelineQuery { mismatchedRunTimeline(section) }
            val response =
                mvc(controller(timelineQuery = query))
                    .perform(scopedRequest(path = "$requestPath/timeline"))
                    .andExpect(status().isConflict)
                    .andExpect(jsonPath("$.status").value("SCOPE_MISMATCH"))
                    .andExpect(jsonPath("$.timeline").doesNotExist())
                    .andReturn()
                    .response.contentAsString

            assertThat(response).doesNotContain("other-run", "secret-invocation", "secret-provider")
        }
    }

    private fun mismatchedRunTimeline(section: GovernanceSection) =
        SemanticTimeline(
            workflowRunId = "other-run",
            history = AttemptHistoryState.RECORDED,
            invocations =
                listOf(
                    dev.tramai.security.timeline.InvocationTimeline(
                        "secret-invocation",
                        null,
                        listOf(unrelatedObservation().copy(workflowRunId = "other-run")),
                    ),
                ),
            usage = null,
            governance = section,
            correlation = CorrelationEvidence.NONE,
        )

    private fun governedTimelineQuery(project: (TimelineRequest) -> SemanticTimeline): SemanticTimelineQuery =
        object : GovernedSemanticTimelineQuery {
            override fun timeline(request: TimelineRequest): SemanticTimeline = project(request)

            override fun governedTimeline(
                request: TimelineRequest,
                identity: GovernedRunIdentity,
            ): SemanticTimeline {
                require(request.workflowRunId == identity.runId.value)
                return project(request)
            }
        }

    @Test
    fun `unbound reconstruction and timeline outcomes withhold unrelated run evidence`() {
        val observation = unrelatedObservation()
        val outcomes = unboundOutcomes()
        for ((section, expected, code) in outcomes) {
            val query =
                governedTimelineQuery {
                    SemanticTimeline(
                        "run-1",
                        AttemptHistoryState.RECORDED,
                        listOf(
                            dev.tramai.security.timeline
                                .InvocationTimeline("secret-invocation", null, listOf(observation)),
                        ),
                        null,
                        section,
                        CorrelationEvidence.NONE,
                    )
                }
            val reconstructor =
                EvidenceBackedReconstructor(
                    query,
                    HistoricalConfigurationSource {
                        HistoricalConfigurationReference.Recorded(policyVersion = "secret-historical-policy")
                    },
                )
            val response =
                mvc(controller(timelineQuery = query, reconstructor = reconstructor))
                    .perform(scopedRequest(path = "$requestPath/reconstruction"))
                    .andExpect(status().`is`(code))
                    .andExpect(jsonPath("$.status").value(expected))
                    .andExpect(jsonPath("$.reconstruction").doesNotExist())
                    .andReturn()
                    .response.contentAsString
            assertThat(response).doesNotContain("secret", "other", "invocation", "policy")
            val timelineStatus = if (section == GovernanceSection.NotMaterialized) "NOT_MATERIALIZED" else expected
            val timeline =
                mvc(controller(timelineQuery = query))
                    .perform(scopedRequest(path = "$requestPath/timeline"))
                    .andExpect(status().`is`(code))
                    .andExpect(jsonPath("$.status").value(timelineStatus))
                    .andExpect(jsonPath("$.timeline").doesNotExist())
                    .andReturn()
                    .response.contentAsString
            assertThat(timeline).doesNotContain("secret", "other", "invocation")
        }
    }

    private fun unboundOutcomes() =
        listOf(
            Triple(GovernanceSection.NotMaterialized, "NOT_AVAILABLE", 404),
            Triple(GovernanceSection.NotConfigured, "NOT_AVAILABLE", 404),
            Triple(GovernanceSection.NotQueried, "NOT_AVAILABLE", 404),
            Triple(GovernanceSection.UnsupportedFormat("secret-format"), "UNSUPPORTED_FORMAT", 409),
            Triple(GovernanceSection.InvalidStoredProjection("secret-invalid"), "INVALID_STORED_PROJECTION", 409),
            Triple(
                GovernanceSection.InvalidStoredProjection(
                    "stored governance projection identity does not match the requested scope: secret",
                ),
                "SCOPE_MISMATCH",
                409,
            ),
            Triple(
                GovernanceSection.Snapshot(
                    projection().copy(identity = projection().identity.copy(workloadId = "other")),
                ),
                "SCOPE_MISMATCH",
                409,
            ),
        )

    private fun unrelatedObservation(): dev.tramai.core.observation.attempt.ModelAttemptObservation =
        dev.tramai.core.observation.attempt.ModelAttemptObservation(
            invocationId = "secret-invocation",
            attempt = 0,
            workflowRunId = "run-1",
            correlationId = null,
            routeIndex = 0,
            providerId = "secret-provider",
            requestedModel = "model",
            reportedModel = "model",
            startedAt = Instant.parse("2026-10-21T10:00:00Z"),
            completedAt = Instant.parse("2026-10-21T10:00:01Z"),
            durationMillis = 1000,
            outcome = dev.tramai.core.observation.attempt.AttemptOutcome.SUCCEEDED,
            failureCategory = null,
            finishReason = "STOP",
            finishReasonReported = false,
            inputTokens = 10,
            outputTokens = 5,
            thinkingTokens = null,
            provenance = dev.tramai.core.observation.attempt.AttemptProvenance.OBSERVED_IN_PROCESS,
        )

    @Test
    fun `controller remains constructible when only governance service is wired`() {
        val controller = controller(GovernanceQueryService { GovernanceQueryResult.NotMaterialized })

        mvc(controller)
            .perform(scopedRequest())
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.status").value("NOT_MATERIALIZED"))
    }

    private fun controller(
        governanceService: GovernanceQueryService? = null,
        timelineQuery: SemanticTimelineQuery? = null,
        reconstructor: EvidenceBackedReconstructor? = null,
        authoritativeConfigurationVersion: String = "17",
    ): GovernanceInspectionRestController {
        val beans =
            buildMap<String, Any> {
                governanceService?.let { put("governanceQueryService", it) }
                timelineQuery?.let { put("timelineQuery", it) }
                reconstructor?.let { put("reconstructor", it) }
                put("workloadQueries", workloadQueries(authoritativeConfigurationVersion))
            }
        val factory = StaticListableBeanFactory(beans)
        return GovernanceInspectionRestController(
            factory.getBeanProvider(GovernanceQueryService::class.java),
            factory.getBeanProvider(dev.tramai.security.timeline.SemanticTimelineQuery::class.java),
            factory.getBeanProvider(dev.tramai.security.reconstruction.EvidenceBackedReconstructor::class.java),
            factory.getBeanProvider(WorkloadControlPlaneQueries::class.java),
        )
    }

    private fun workloadQueries(configurationVersion: String) =
        object : WorkloadControlPlaneQueries {
            override suspend fun listAuthoritative(): List<ClassifiedRead> = listOf(read(configurationVersion))

            override suspend fun authoritative(
                workloadId: WorkloadId,
                environmentId: EnvironmentId,
                deploymentId: DeploymentId,
            ): ClassifiedRead? =
                if (workloadId.value == "claims" && environmentId.value == "production" &&
                    deploymentId.value == "amsterdam-1"
                ) {
                    read(configurationVersion)
                } else {
                    null
                }

            override suspend fun projection(
                workloadId: WorkloadId,
                environmentId: EnvironmentId,
                deploymentId: DeploymentId,
            ): ClassifiedRead? = null

            private fun read(version: String) =
                ClassifiedRead(
                    WorkloadExposure(
                        WorkloadDeploymentIdentity(
                            WorkloadId("claims"),
                            WorkloadConfigurationIdentity(
                                ConfigurationId("claims-prod"),
                                ConfigurationVersion(version),
                            ),
                            EnvironmentId("production"),
                            DeploymentId("amsterdam-1"),
                        ),
                        WorkloadMetadata("owner", "purpose"),
                        WorkloadLifecycleState.ACTIVE,
                        WorkloadStateVersion(1),
                    ),
                    QueryConsistency.AUTHORITATIVE,
                    WorkloadStateVersion(1),
                )
        }

    private fun scopedRequest(
        configurationVersion: String = "17",
        path: String = requestPath,
    ) = get(path).apply {
        scopeParams.filterKeys { it != "configurationVersion" }.forEach { (key, value) -> param(key, value) }
        param("configurationVersion", configurationVersion)
    }

    private fun mvc(
        controller: GovernanceInspectionRestController,
        capabilities: Set<OperatorCapability> = setOf(OperatorCapability.INSPECT_GOVERNANCE),
    ): MockMvc =
        MockMvcBuilders
            .standaloneSetup(controller)
            .setMessageConverters(MappingJackson2HttpMessageConverter(objectMapper))
            .setCustomArgumentResolvers(authorityResolver(capabilities))
            .build()

    private fun authorityResolver(capabilities: Set<OperatorCapability>) =
        object : HandlerMethodArgumentResolver {
            override fun supportsParameter(parameter: org.springframework.core.MethodParameter): Boolean =
                parameter.parameterType == OperatorAuthority::class.java

            override fun resolveArgument(
                parameter: org.springframework.core.MethodParameter,
                mavContainer: org.springframework.web.method.support.ModelAndViewContainer?,
                webRequest: org.springframework.web.context.request.NativeWebRequest,
                binderFactory: org.springframework.web.bind.support.WebDataBinderFactory?,
            ): Any =
                OperatorAuthority(
                    OperatorPrincipal(
                        "governance-reader",
                        "https://issuer.example",
                        Instant.parse("2026-06-26T08:00:00Z"),
                        capabilities,
                    ),
                )
        }

    private fun projection() =
        GovernanceProjectionView(
            identity = GovernanceProjectionIdentity("claims", "production", "amsterdam-1", "run-1"),
            formatVersion = "governance-read-model.v1",
            materializedAt = Instant.parse("2026-06-26T08:00:00Z"),
            provenance = GovernanceSourceProvenance(1L, 0L, null, "revision-1", ReadConsistency.INDEPENDENT_SOURCES),
            currency =
                GovernanceCurrencyAssessment(
                    SourceCurrency.UNKNOWN,
                    SourceCurrency.UNKNOWN,
                    "no fresh observation",
                ),
            registration = fact(FactAuthority.AUTHORITATIVE_PERSISTED, FactFreshness.CURRENT_AT_VERSION, 1L),
            declaredRunIdentity =
                fact(
                    FactAuthority.PRODUCER_DECLARED,
                    FactFreshness.STALE_OR_UNKNOWN,
                    null,
                    listOf("identity authenticity"),
                ),
            decisions = emptyList(),
            telemetry = fact(FactAuthority.NOT_OBSERVED, FactFreshness.ABSENT, null, emptyList(), false),
        )

    private fun fact(
        authority: FactAuthority,
        freshness: FactFreshness,
        observedVersion: Long?,
        mustNotInfer: List<String> = emptyList(),
        valuePresent: Boolean = true,
    ) = GovernanceFactSummary(
        authority = authority,
        freshness = freshness,
        established = "read established",
        mustNotInfer = mustNotInfer,
        valuePresent = valuePresent,
        observedVersion = observedVersion,
    )
}
