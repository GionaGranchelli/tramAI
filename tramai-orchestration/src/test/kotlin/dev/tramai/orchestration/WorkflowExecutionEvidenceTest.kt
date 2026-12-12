package dev.tramai.orchestration

import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.WorkflowStepExecutionIdentity
import dev.tramai.core.observation.workflow.WorkflowStepExecutionScope
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.testing.observation.InMemoryWorkflowTraceEventStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import java.net.http.HttpClient
import java.time.Clock
import kotlin.test.Test

class WorkflowExecutionEvidenceTest {
    @Test
    fun `missing execution identity does not create an edge across the missing step`() =
        runBlocking<Unit> {
            val steps =
                listOf("first", "missing", "last").map { name ->
                    LocalWorkflowStep<Int>(name) { state, _ -> state + 1 }
                }
            var call = 0
            val source =
                WorkflowObservationIdentitySource {
                    when (++call) {
                        1 -> "first-id"
                        2 -> error("unavailable")
                        else -> "last-id"
                    }
                }
            val policy = StopPolicy()
            val runner =
                WorkflowRunner(
                    name = "partial",
                    steps = steps,
                    resultSelector = { it },
                    stopPolicy = policy,
                    runtimeServices =
                        WorkflowStepExecutionServices(
                            clock = Clock.systemUTC(),
                            httpTransport = JdkHttpTransport(HttpClient.newHttpClient()),
                            outboundNetworkPolicy = OutboundNetworkPolicies.defenceInDepth(),
                            externalStepExecutorResolver = NoOpExternalStepExecutorResolver,
                            failureDiagnosticObserver = NoOpWorkflowStepFailureDiagnosticObserver,
                            observationIdentitySource = source,
                        ),
                    definitionCompatibility = workflowDefinitionCompatibility("partial", "1", null, policy, steps),
                )
            val store = InMemoryWorkflowTraceEventStore()
            assertThat(
                runner.run(0, WorkflowContext(workflowId = "run"), WorkflowTraceRecordingObserver(store), null),
            ).isEqualTo(3)
            val starts =
                store
                    .findByWorkflowRun("run")
                    .filter { it.kind == WorkflowTraceEventKind.STEP_STARTED }
                    .associateBy { it.stepName }
            assertThat(starts.getValue("first").metadata["stepExecutionId"]).isEqualTo("first-id")
            assertThat(starts.getValue("missing").metadata).doesNotContainKey("stepExecutionId")
            assertThat(starts.getValue("last").metadata["stepExecutionId"]).isEqualTo("last-id")
            assertThat(starts.getValue("last").metadata).doesNotContainKey("predecessorExecutionIds")
            Unit
        }

    @OptIn(ExperimentalTramaiInternalApi::class)
    @Test
    fun `identity source failure keeps the workflow successful without leaking an enclosing identity`() =
        runBlocking<Unit> {
            val steps =
                listOf(
                    LocalWorkflowStep<Int>("step") { state, _ ->
                        assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
                        state + 1
                    },
                )
            val policy = StopPolicy()
            val runner =
                WorkflowRunner(
                    name = "failure",
                    steps = steps,
                    resultSelector = { it },
                    stopPolicy = policy,
                    runtimeServices =
                        WorkflowStepExecutionServices(
                            clock = Clock.systemUTC(),
                            httpTransport = JdkHttpTransport(HttpClient.newHttpClient()),
                            outboundNetworkPolicy = OutboundNetworkPolicies.defenceInDepth(),
                            externalStepExecutorResolver = NoOpExternalStepExecutorResolver,
                            failureDiagnosticObserver = NoOpWorkflowStepFailureDiagnosticObserver,
                            observationIdentitySource = WorkflowObservationIdentitySource { error("unavailable") },
                        ),
                    definitionCompatibility = workflowDefinitionCompatibility("failure", "1", null, policy, steps),
                )
            val store = InMemoryWorkflowTraceEventStore()
            val outer = WorkflowStepExecutionIdentity("outer", "step")
            withContext(WorkflowStepExecutionScope(outer)) {
                assertThat(
                    runner.run(0, WorkflowContext(workflowId = "inner"), WorkflowTraceRecordingObserver(store), null),
                ).isEqualTo(1)
                assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isEqualTo(outer)
            }
            assertThat(
                store.findByWorkflowRun("inner").single { it.kind == WorkflowTraceEventKind.STEP_STARTED }.metadata,
            ).doesNotContainKey("stepExecutionId")
            Unit
        }

    @OptIn(ExperimentalTramaiInternalApi::class)
    @Test
    fun `ungoverned nested workflow does not inherit a governed identity even with the same run id`() =
        runBlocking<Unit> {
            val deployment =
                dev.tramai.core.identity.WorkloadDeploymentIdentity(
                    dev.tramai.core.identity
                        .WorkloadId("claims"),
                    dev.tramai.core.identity.WorkloadConfigurationIdentity(
                        dev.tramai.core.identity
                            .ConfigurationId("cfg"),
                        dev.tramai.core.identity
                            .ConfigurationVersion("1"),
                    ),
                    dev.tramai.core.identity
                        .EnvironmentId("prod"),
                    dev.tramai.core.identity
                        .DeploymentId("east"),
                )
            val identity =
                dev.tramai.core.identity
                    .GovernedRunIdentity(
                        deployment,
                        dev.tramai.core.identity
                            .RunId("same"),
                    )
            val inner =
                workflow<Int>("inner") {
                    localStep("check", transform = { value, _ ->
                        assertThat(
                            dev.tramai.core.identity.GovernedRunScope
                                .currentThreadIdentity(),
                        ).isNull()
                        value + 1
                    })
                }.build { it }
            val events = InMemoryWorkflowTraceEventStore()
            withContext(
                dev.tramai.core.identity
                    .GovernedRunScope(identity),
            ) {
                assertThat(
                    inner.run(
                        0,
                        context = WorkflowContext(workflowId = "same"),
                        observer = WorkflowTraceRecordingObserver(events),
                    ),
                ).isEqualTo(1)
                assertThat(
                    dev.tramai.core.identity.GovernedRunScope
                        .currentThreadIdentity(),
                ).isEqualTo(identity)
            }
            assertThat(events.findByWorkflowRun("same")).allSatisfy {
                assertThat(
                    dev.tramai.core.observation.workflow.GovernedTraceAttribution
                        .matches(it, identity),
                ).isFalse()
            }
            Unit
        }

    @Test
    fun `observation identity failure cannot change the selected workflow branch`() =
        runBlocking<Unit> {
            val steps =
                listOf<InternalWorkflowStep<Int>>(
                    BranchWorkflowStep(
                        name = "route",
                        select = { value -> if (value > 0) "eligible" else "denied" },
                        branches =
                            mapOf(
                                "eligible" to listOf(LocalWorkflowStep("approve") { value, _ -> value + 10 }),
                                "denied" to listOf(LocalWorkflowStep("reject") { value, _ -> value - 10 }),
                            ),
                        defaultSteps = null,
                    ),
                )
            val policy = StopPolicy()

            fun runner(source: WorkflowObservationIdentitySource) =
                WorkflowRunner(
                    name = "route",
                    steps = steps,
                    resultSelector = { it },
                    stopPolicy = policy,
                    runtimeServices =
                        WorkflowStepExecutionServices(
                            clock = Clock.systemUTC(),
                            httpTransport = JdkHttpTransport(HttpClient.newHttpClient()),
                            outboundNetworkPolicy = OutboundNetworkPolicies.defenceInDepth(),
                            externalStepExecutorResolver = NoOpExternalStepExecutorResolver,
                            failureDiagnosticObserver = NoOpWorkflowStepFailureDiagnosticObserver,
                            observationIdentitySource = source,
                        ),
                    definitionCompatibility = workflowDefinitionCompatibility("route", "1", null, policy, steps),
                )
            val outcomes =
                listOf(
                    WorkflowObservationIdentitySource { "valid-observation-id" },
                    WorkflowObservationIdentitySource { error("unavailable") },
                ).map { source ->
                    val store = InMemoryWorkflowTraceEventStore()
                    val result =
                        runner(source).run(
                            1,
                            WorkflowContext(workflowId = "run"),
                            WorkflowTraceRecordingObserver(store),
                            null,
                        )
                    result to
                        store
                            .findByWorkflowRun("run")
                            .single {
                                it.kind == WorkflowTraceEventKind.BRANCH_EVALUATED
                            }.branchTarget
                }
            assertThat(outcomes).containsExactly(11 to "eligible", 11 to "eligible")
            Unit
        }

    @Test
    fun `identity source failures produce unavailable evidence and propagate cancellation`() {
        val failed = WorkflowObservationIdentitySource { error("unavailable") }
        val blank = WorkflowObservationIdentitySource { " " }
        val ambiguous = WorkflowObservationIdentitySource { "first,second" }
        val rootLineage = WorkflowExecutionLineage(parentExecutionId = null, predecessorExecutionIds = emptyList())
        assertThat(newWorkflowExecutionEvidence("run", rootLineage, source = failed)).isNull()
        assertThat(newWorkflowExecutionEvidence("run", rootLineage, source = blank)).isNull()
        assertThat(newWorkflowExecutionEvidence("run", rootLineage, source = ambiguous)).isNull()
        val cancellation = CancellationException("cancelled")
        val cancelled = WorkflowObservationIdentitySource { throw cancellation }
        assertThatThrownBy { newWorkflowExecutionEvidence("run", rootLineage, source = cancelled) }
            .isSameAs(cancellation)
    }

    @OptIn(ExperimentalTramaiInternalApi::class)
    @Test
    fun `nested blank run suppresses outer attribution and restores it afterwards`() =
        runBlocking<Unit> {
            val inner =
                workflow<Int>("inner-blank") {
                    localStep("inner-step", transform = { state, _ ->
                        assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
                        state + 1
                    })
                }.build { it }
            val outer =
                workflow<Int>("outer") {
                    localStep("outer-step", transform = { state, _ ->
                        val value = inner.run(state, context = WorkflowContext(workflowId = ""))
                        assertThat(WorkflowStepExecutionScope.currentThreadIdentity()?.workflowRunId)
                            .isEqualTo("outer-run")
                        value
                    })
                }.build { it }
            val observer = WorkflowTraceRecordingObserver(InMemoryWorkflowTraceEventStore())
            assertThat(outer.run(0, context = WorkflowContext(workflowId = "outer-run"), observer = observer))
                .isEqualTo(1)
            Unit
        }

    @Test
    fun `missing run identity does not make an observed workflow fail`() =
        runBlocking<Unit> {
            val store = InMemoryWorkflowTraceEventStore()
            val workflow =
                workflow<Int>("blank-run") {
                    localStep("plain", transform = { state, _ -> state + 1 })
                }.build { it }
            val result =
                workflow.run(
                    0,
                    context = WorkflowContext(workflowId = ""),
                    observer = WorkflowTraceRecordingObserver(store),
                )
            assertThat(result).isEqualTo(1)
            Unit
        }

    @OptIn(ExperimentalTramaiInternalApi::class)
    @Test
    fun `nested unobserved workflow cannot attribute its calls to the enclosing run`() =
        runBlocking<Unit> {
            val inner =
                workflow<Int>("inner") {
                    localStep("inner-step", transform = { state, _ ->
                        assertThat(WorkflowStepExecutionScope.currentThreadIdentity()?.workflowRunId)
                            .isEqualTo("inner-run")
                        state + 1
                    })
                }.build { it }
            val outer =
                workflow<Int>("outer") {
                    localStep("outer-step", transform = { state, _ ->
                        val value = inner.run(state, context = WorkflowContext(workflowId = "inner-run"))
                        assertThat(WorkflowStepExecutionScope.currentThreadIdentity()?.workflowRunId)
                            .isEqualTo("outer-run")
                        value
                    })
                }.build { it }
            val store = InMemoryWorkflowTraceEventStore()
            val result =
                outer.run(
                    0,
                    context = WorkflowContext(workflowId = "outer-run"),
                    observer = WorkflowTraceRecordingObserver(store),
                )
            assertThat(result).isEqualTo(1)
            Unit
        }

    @OptIn(ExperimentalTramaiInternalApi::class)
    @Test
    fun `workflow without evidence consumer does not establish a step observation context`() =
        runBlocking<Unit> {
            val workflow =
                workflow<Int>("unobserved") {
                    localStep("plain", transform = { state, _ ->
                        assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
                        state + 1
                    })
                }.build { it }
            assertThat(workflow.run(0)).isEqualTo(1)
            Unit
        }

    @Test
    fun `selected branch belongs to its enclosing execution without claiming the parent already completed`() =
        runBlocking<Unit> {
            val store = InMemoryWorkflowTraceEventStore()
            val workflow =
                workflow<Int>("branch") {
                    branchStep(name = "route", select = { "eligible" }) {
                        branch("eligible") { localStep("summary", transform = { state, _ -> state + 1 }) }
                        branch("denied") { localStep("denied-step", transform = { state, _ -> state - 1 }) }
                    }
                }.build { it }
            assertThat(
                workflow.run(
                    0,
                    context = WorkflowContext(workflowId = "run"),
                    observer = WorkflowTraceRecordingObserver(store),
                ),
            ).isEqualTo(1)
            val events = store.findByWorkflowRun("run")
            val starts = events.filter { it.kind == WorkflowTraceEventKind.STEP_STARTED }.associateBy { it.stepName }
            assertThat(starts.keys).containsExactlyInAnyOrder("route", "summary")
            val parent = starts.getValue("route").metadata.getValue("stepExecutionId")
            val child = starts.getValue("summary")
            assertThat(child.metadata["parentStepExecutionId"]).isEqualTo(parent)
            assertThat(child.metadata["predecessorExecutionIds"]).isEqualTo(parent)
            val completion =
                events.single { it.kind == WorkflowTraceEventKind.STEP_COMPLETED && it.stepName == "summary" }
            assertThat(completion.metadata["stepExecutionId"]).isEqualTo(child.metadata.getValue("stepExecutionId"))
            assertThat(completion.durationMillis).isNotNull()
            val selected = events.single { it.kind == WorkflowTraceEventKind.BRANCH_EVALUATED }
            assertThat(selected.branchTarget).isEqualTo("eligible")
            assertThat(selected.metadata["stepExecutionId"]).isEqualTo(parent)
            Unit
        }

    @Test
    fun `parallel branches retain independent identities when they finish out of order`() =
        runBlocking<Unit> {
            val store = InMemoryWorkflowTraceEventStore()
            val secondFinished = CompletableDeferred<Unit>()
            val workflow =
                workflow<Int>("parallel") {
                    parallelStep(
                        name = "work",
                        items = { listOf(0, 1) },
                        invoke = { item ->
                            if (item == 0) secondFinished.await() else secondFinished.complete(Unit)
                            item
                        },
                        merge = { state, values -> state + values.sum() },
                    )
                }.build { it }
            assertThat(
                workflow.run(
                    0,
                    context = WorkflowContext(workflowId = "run"),
                    observer = WorkflowTraceRecordingObserver(store),
                ),
            ).isEqualTo(1)
            val events = store.findByWorkflowRun("run")
            val starts = events.filter { it.kind == WorkflowTraceEventKind.STEP_STARTED }.associateBy { it.stepName }
            val parent = starts.getValue("work").metadata.getValue("stepExecutionId")
            val first = starts.getValue("work[0]").metadata.getValue("stepExecutionId")
            val second = starts.getValue("work[1]").metadata.getValue("stepExecutionId")
            assertThat(setOf(parent, first, second)).hasSize(3)
            assertThat(starts.getValue("work[0]").metadata["parentStepExecutionId"]).isEqualTo(parent)
            assertThat(starts.getValue("work[1]").metadata["parentStepExecutionId"]).isEqualTo(parent)
            assertThat(starts.getValue("work[0]").metadata).doesNotContainKey("predecessorExecutionIds")
            assertThat(starts.getValue("work[1]").metadata).doesNotContainKey("predecessorExecutionIds")
            val finishes = events.filter { it.kind == WorkflowTraceEventKind.STEP_COMPLETED && it.stepName != "work" }
            assertThat(finishes.map { it.metadata["stepExecutionId"] }).containsExactly(second, first)
            Unit
        }

    @Test
    fun `sequential steps record distinct executions and the actual predecessor`() =
        runBlocking<Unit> {
            val store = InMemoryWorkflowTraceEventStore()
            val workflow =
                workflow<Int>("sequential") {
                    localStep("first", transform = { state, _ -> state + 1 })
                    localStep("second", transform = { state, _ -> state + 1 })
                }.build { it }

            assertThat(
                workflow.run(
                    0,
                    context = WorkflowContext(workflowId = "run"),
                    observer = WorkflowTraceRecordingObserver(store),
                ),
            ).isEqualTo(2)
            val starts = store.findByWorkflowRun("run").filter { it.kind == WorkflowTraceEventKind.STEP_STARTED }
            assertThat(starts.map { it.stepName }).containsExactly("first", "second")
            val firstId = starts[0].metadata["stepExecutionId"]
            val secondId = starts[1].metadata["stepExecutionId"]
            assertThat(firstId).isNotBlank()
            assertThat(secondId).isNotBlank().isNotEqualTo(firstId)
            assertThat(starts[0].metadata).doesNotContainKey("predecessorExecutionIds")
            assertThat(starts[1].metadata["predecessorExecutionIds"]).isEqualTo(firstId)
            val finished = store.findByWorkflowRun("run").filter { it.kind == WorkflowTraceEventKind.STEP_COMPLETED }
            assertThat(finished.map { it.metadata["stepExecutionId"] }).containsExactly(firstId, secondId)
            Unit
        }

    @Test
    fun `retry retains a distinct execution identity and links to the persisted prior attempt`() =
        runBlocking<Unit> {
            val store = InMemoryWorkflowTraceEventStore()
            val workflow =
                workflow<Int>("retry") {
                    localStep("charge", transform = { state, _ -> state + 1 })
                }.build { it }
            var attemptNumber = 0
            val authority =
                StepAttemptAuthority { workflowName, workflowId, stepName ->
                    attemptNumber += 1
                    PersistedStepAttempt(
                        workflowName = workflowName,
                        workflowId = workflowId,
                        stepName = stepName,
                        attemptId = "attempt-$attemptNumber",
                        retryOfAttemptId = if (attemptNumber == 1) null else "attempt-1",
                    )
                }
            val observer = WorkflowTraceRecordingObserver(store)

            repeat(2) {
                withContext(StepAttemptAuthorityScope(authority)) {
                    workflow.run(
                        initialState = 0,
                        context = WorkflowContext(workflowId = "retry-run"),
                        observer = observer,
                    )
                }
            }

            val starts = store.findByWorkflowRun("retry-run").filter { it.kind == WorkflowTraceEventKind.STEP_STARTED }
            assertThat(starts).hasSize(2)
            val executionIds = starts.map { it.metadata.getValue("stepExecutionId") }
            assertThat(executionIds).doesNotHaveDuplicates()
            assertThat(starts[0].metadata["persistedStepAttemptId"]).isEqualTo("attempt-1")
            assertThat(starts[0].metadata).doesNotContainKey("retryOfStepAttemptId")
            assertThat(starts[1].metadata["persistedStepAttemptId"]).isEqualTo("attempt-2")
            assertThat(starts[1].metadata["retryOfStepAttemptId"]).isEqualTo("attempt-1")
        }
}
