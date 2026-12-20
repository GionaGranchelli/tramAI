package dev.tramai.server

import dev.tramai.controlplane.ConfigurationFingerprint
import dev.tramai.controlplane.InMemoryWorkloadRegistrationStore
import dev.tramai.controlplane.LifecycleTransitionOutcome
import dev.tramai.controlplane.WorkloadAdmissionRejectedException
import dev.tramai.controlplane.WorkloadLifecycleState
import dev.tramai.controlplane.WorkloadRegistrationAuthority
import dev.tramai.controlplane.WorkloadStateVersion
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.identity.WorkloadMetadata
import dev.tramai.orchestration.InMemoryWorkflowCheckpointStore
import dev.tramai.orchestration.WorkflowPersistence
import dev.tramai.orchestration.WorkflowStateCodec
import dev.tramai.orchestration.recoverGovernedRun
import dev.tramai.orchestration.workflow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 0.7.1d server-level governed runs.
 *
 * Two rules, deliberately different:
 *
 * - NEW execution: the configured deployment must BE the authoritative registration (ACTIVE).
 * - CONTINUATION: the identity persisted with the run is authoritative; the configured
 *   deployment must merely match it. Lifecycle is never re-consulted, because a continuation
 *   is not a new execution.
 */
class ServerGovernedRunAttributionTest {
    private companion object {
        const val FAST = "governed-fast"
        const val DELAYED = "governed-delayed"
        const val CONFIG_VERSION = "17"
        const val DEPLOYMENT = "eu-west-amsterdam-01"

        const val FAST_WAIT_MS = 10_000L
        const val DELAY_MS = 200L
    }

    private object StringStateCodec : WorkflowStateCodec<String> {
        override fun encode(state: String): String = state

        override fun decode(payload: String): String = payload
    }

    private object PassthroughSignatureVerifier : WebhookSignatureVerifier {
        override val name: String = "passthrough"

        override fun verify(
            payload: String,
            headers: Map<String, String>,
        ): Boolean = true
    }

    private fun deployment(
        deploymentId: String = DEPLOYMENT,
        configurationVersion: String = CONFIG_VERSION,
    ): WorkloadDeploymentIdentity =
        WorkloadDeploymentIdentity(
            workloadId = WorkloadId("claims"),
            configuration =
                WorkloadConfigurationIdentity(
                    id = ConfigurationId("claims-prod"),
                    version = ConfigurationVersion(configurationVersion),
                ),
            environmentId = EnvironmentId("production"),
            deploymentId = DeploymentId(deploymentId),
        )

    private class Fixture {
        val runStore = WorkflowRunStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val registry = WorkflowRegistry()
        val fastCheckpoints = InMemoryWorkflowCheckpointStore()
        val delayedCheckpoints = InMemoryWorkflowCheckpointStore()
        val fastExecutions = AtomicInteger()
        val delayedSteps = CopyOnWriteArrayList<String>()

        init {
            registry.register(
                workflow =
                    workflow<String>(name = FAST, definitionVersion = "1.0.0") {
                        localStep("count") { state, _ ->
                            fastExecutions.incrementAndGet()
                            "$state-done"
                        }
                    }.build { it },
                stateCodec = StringStateCodec,
                defaultPersistence = {
                    WorkflowPersistence(
                        checkpointStore = fastCheckpoints,
                        stateCodec = StringStateCodec,
                        deleteCheckpointOnCompletion = false,
                    )
                },
            )
            registry.register(
                workflow =
                    workflow<String>(name = DELAYED, definitionVersion = "1.0.0") {
                        delayStep("pause", DELAY_MS, TimeUnit.MILLISECONDS)
                        localStep("after") { state, _ ->
                            delayedSteps += state
                            "$state-after"
                        }
                    }.build { it },
                stateCodec = StringStateCodec,
                defaultPersistence = {
                    WorkflowPersistence(
                        checkpointStore = delayedCheckpoints,
                        stateCodec = StringStateCodec,
                        deleteCheckpointOnCompletion = false,
                    )
                },
            )
        }

        fun controller(governance: ServerGovernance): WorkflowController =
            WorkflowController(
                registry = registry,
                runStore = runStore,
                workflowExecutionScope = scope,
                signatureVerifier = PassthroughSignatureVerifier,
            ).also { it.serverGovernance = governance }

        fun waitForStatus(
            workflowName: String,
            workflowId: String,
            expected: WorkflowRunStatus,
        ) {
            val deadline = System.currentTimeMillis() + FAST_WAIT_MS
            while (System.currentTimeMillis() < deadline) {
                if (runStore.get(workflowName, workflowId).status == expected) return
                Thread.sleep(10)
            }
            throw AssertionError(
                "run $workflowId of $workflowName did not reach $expected " +
                    "(was ${runStore.get(workflowName, workflowId).status})",
            )
        }

        fun persistenceOf(workflowName: String): WorkflowPersistence<String> =
            if (workflowName == FAST) {
                WorkflowPersistence(
                    checkpointStore = fastCheckpoints,
                    stateCodec = StringStateCodec,
                    deleteCheckpointOnCompletion = false,
                )
            } else {
                WorkflowPersistence(
                    checkpointStore = delayedCheckpoints,
                    stateCodec = StringStateCodec,
                    deleteCheckpointOnCompletion = false,
                )
            }
    }

    private fun registered(
        identity: WorkloadDeploymentIdentity = deployment(),
        lifecycle: WorkloadLifecycleState = WorkloadLifecycleState.ACTIVE,
    ): WorkloadRegistrationAuthority {
        val store = InMemoryWorkloadRegistrationStore()
        val authority = WorkloadRegistrationAuthority(store)
        runBlocking {
            authority.register(
                identity = identity,
                configurationFingerprint = ConfigurationFingerprint("fp-claims-prod-1"),
                metadata = WorkloadMetadata(owner = "team-claims", purpose = "claims processing"),
            )
            if (lifecycle != WorkloadLifecycleState.ACTIVE) {
                val current = store.find(identity.workloadId, identity.environmentId, identity.deploymentId)!!
                authority.transitionLifecycle(
                    workloadId = identity.workloadId,
                    environmentId = identity.environmentId,
                    deploymentId = identity.deploymentId,
                    expectedVersion = current.stateVersion,
                    target = lifecycle,
                )
            }
        }
        return authority
    }

    // ─── New execution ──────────────────────────────────────────────────────────

    @Test
    fun `a registered active deployment starts a governed run with a fresh run id`() {
        val fixture = Fixture()
        val controller = fixture.controller(ServerGovernance.of(deployment(), registered()))

        val response = controller.runWorkflow(FAST, "seed", idempotencyKey = null)
        fixture.waitForStatus(FAST, response.workflowId, WorkflowRunStatus.COMPLETED)

        val recovered =
            runBlocking { fixture.persistenceOf(FAST).recoverGovernedRun(FAST, response.workflowId) }
        assertThat(recovered).isNotNull
        assertThat(recovered!!.identity.deployment).isEqualTo(deployment())
        // The run id IS the canonical RunId: no second identifier is generated.
        assertThat(recovered.identity.runId.value).isEqualTo(response.workflowId)
    }

    @Test
    fun `two governed runs of the same deployment get distinct run ids`() {
        val fixture = Fixture()
        val controller = fixture.controller(ServerGovernance.of(deployment(), registered()))

        val first = controller.runWorkflow(FAST, "one", idempotencyKey = null)
        val second = controller.runWorkflow(FAST, "two", idempotencyKey = null)

        assertThat(first.workflowId).isNotEqualTo(second.workflowId)
        fixture.waitForStatus(FAST, second.workflowId, WorkflowRunStatus.COMPLETED)
    }

    @Test
    fun `an unregistered deployment creates no run record and executes nothing`() {
        val fixture = Fixture()
        val controller =
            fixture.controller(ServerGovernance.of(deployment(deploymentId = "eu-central-frankfurt-01"), registered()))

        assertThrows<WorkloadAdmissionRejectedException> {
            controller.runWorkflow(FAST, "seed", idempotencyKey = null)
        }

        assertThat(fixture.runStore.list(FAST, offset = 0, limit = 50)).isEmpty()
        assertThat(fixture.fastExecutions.get()).isZero()
    }

    @Test
    fun `a suspended or retired deployment cannot start a new run`() {
        listOf(WorkloadLifecycleState.SUSPENDED, WorkloadLifecycleState.RETIRED).forEach { lifecycle ->
            val fixture = Fixture()
            val controller =
                fixture.controller(ServerGovernance.of(deployment(), registered(lifecycle = lifecycle)))

            val failure =
                assertThrows<WorkloadAdmissionRejectedException> {
                    controller.runWorkflow(FAST, "seed", idempotencyKey = null)
                }

            assertThat(failure.reason).isEqualTo("workload-deployment-not-active")
            assertThat(fixture.runStore.list(FAST, offset = 0, limit = 50)).isEmpty()
        }
    }

    @Test
    fun `a configured identity differing only by configuration version is rejected`() {
        val fixture = Fixture()
        val controller =
            fixture.controller(ServerGovernance.of(deployment(configurationVersion = "18"), registered()))

        val failure =
            assertThrows<WorkloadAdmissionRejectedException> {
                controller.runWorkflow(FAST, "seed", idempotencyKey = null)
            }

        assertThat(failure.reason).isEqualTo("workload-deployment-configuration-mismatch")
        assertThat(fixture.runStore.list(FAST, offset = 0, limit = 50)).isEmpty()
    }

    @Test
    fun `an idempotent retry succeeds even after the registration is suspended`() {
        val fixture = Fixture()
        val authority = registered()
        val controller = fixture.controller(ServerGovernance.of(deployment(), authority))

        val first = controller.runWorkflow(FAST, "seed", idempotencyKey = "idem-1")
        fixture.waitForStatus(FAST, first.workflowId, WorkflowRunStatus.COMPLETED)
        runBlocking {
            val outcome =
                authority.transitionLifecycle(
                    workloadId = WorkloadId("claims"),
                    environmentId = EnvironmentId("production"),
                    deploymentId = DeploymentId(DEPLOYMENT),
                    expectedVersion = WorkloadStateVersion.INITIAL,
                    target = WorkloadLifecycleState.SUSPENDED,
                )
            assertThat(outcome).isInstanceOf(LifecycleTransitionOutcome.Applied::class.java)
        }

        val retry = controller.runWorkflow(FAST, "seed", idempotencyKey = "idem-1")

        assertThat(retry.workflowId).isEqualTo(first.workflowId)
        assertThat(fixture.fastExecutions.get()).isEqualTo(1)
    }

    @Test
    fun `concurrent same-idempotency requests yield one run and one execution`() {
        val fixture = Fixture()
        val controller = fixture.controller(ServerGovernance.of(deployment(), registered()))
        val threads = 8
        val ready = CountDownLatch(threads)
        val go = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(threads)
        val ids = CopyOnWriteArrayList<String>()
        try {
            repeat(threads) {
                executor.submit {
                    ready.countDown()
                    go.await()
                    ids += controller.runWorkflow(FAST, "seed", idempotencyKey = "race-key").workflowId
                }
            }
            ready.await()
            go.countDown()
            executor.shutdown()
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }

        assertThat(ids.toSet()).hasSize(1)
        fixture.waitForStatus(FAST, ids.first(), WorkflowRunStatus.COMPLETED)
        assertThat(fixture.runStore.list(FAST, offset = 0, limit = 50)).hasSize(1)
        assertThat(fixture.fastExecutions.get()).isEqualTo(1)
    }

    // ─── Continuation ───────────────────────────────────────────────────────────

    private fun startDelayed(
        fixture: Fixture,
        governance: ServerGovernance,
        body: String = "seed",
    ): Pair<WorkflowController, String> {
        val controller = fixture.controller(governance)
        val response = controller.runWorkflow(DELAYED, body, idempotencyKey = null)
        fixture.waitForStatus(DELAYED, response.workflowId, WorkflowRunStatus.DELAYED)
        return controller to response.workflowId
    }

    @Test
    fun `a governed suspension and resume preserve the exact identity`() {
        val fixture = Fixture()
        val governance = ServerGovernance.of(deployment(), registered())
        val (controller, runId) = startDelayed(fixture, governance)

        val suspended =
            runBlocking { fixture.persistenceOf(DELAYED).recoverGovernedRun(DELAYED, runId) }!!
        assertThat(suspended.identity.deployment).isEqualTo(deployment())
        assertThat(suspended.identity.runId.value).isEqualTo(runId)

        Thread.sleep(DELAY_MS + 50)
        controller.resumeWorkflow(DELAYED, runId)
        fixture.waitForStatus(DELAYED, runId, WorkflowRunStatus.COMPLETED)

        val resumed = runBlocking { fixture.persistenceOf(DELAYED).recoverGovernedRun(DELAYED, runId) }!!
        assertThat(resumed.identity).isEqualTo(suspended.identity)
    }

    @Test
    fun `a lifecycle change after suspension does not block the existing run`() {
        val fixture = Fixture()
        val authority = registered()
        val governance = ServerGovernance.of(deployment(), authority)
        val (controller, runId) = startDelayed(fixture, governance)

        runBlocking {
            val outcome =
                authority.transitionLifecycle(
                    workloadId = WorkloadId("claims"),
                    environmentId = EnvironmentId("production"),
                    deploymentId = DeploymentId(DEPLOYMENT),
                    expectedVersion = WorkloadStateVersion.INITIAL,
                    target = WorkloadLifecycleState.SUSPENDED,
                )
            assertThat(outcome).isInstanceOf(LifecycleTransitionOutcome.Applied::class.java)
        }

        Thread.sleep(DELAY_MS + 50)
        controller.resumeWorkflow(DELAYED, runId)

        fixture.waitForStatus(DELAYED, runId, WorkflowRunStatus.COMPLETED)
        assertThat(fixture.delayedSteps).containsExactly("seed")
    }

    @Test
    fun `a different server deployment cannot resume the governed run`() {
        val fixture = Fixture()
        val authority = registered()
        val (_, runId) = startDelayed(fixture, ServerGovernance.of(deployment(), authority))

        val other =
            fixture.controller(
                ServerGovernance.of(deployment(deploymentId = "eu-central-frankfurt-01"), authority),
            )

        // Rejected synchronously, before any mutation: the run is still resumable afterwards.
        assertThrows<WorkflowConflictException> { other.resumeWorkflow(DELAYED, runId) }

        assertThat(fixture.runStore.get(DELAYED, runId).status).isEqualTo(WorkflowRunStatus.DELAYED)
        assertThat(fixture.delayedSteps).isEmpty()
    }

    @Test
    fun `an ungoverned server cannot resume a governed checkpoint`() {
        val fixture = Fixture()
        val (_, runId) = startDelayed(fixture, ServerGovernance.of(deployment(), registered()))

        val ungoverned = fixture.controller(ServerGovernance.UNSET)

        assertThrows<WorkflowConflictException> { ungoverned.resumeWorkflow(DELAYED, runId) }

        assertThat(fixture.runStore.get(DELAYED, runId).status).isEqualTo(WorkflowRunStatus.DELAYED)
        assertThat(fixture.delayedSteps).isEmpty()
    }

    @Test
    fun `concurrent resumes admit exactly one winner`() {
        val fixture = Fixture()
        val (controller, runId) = startDelayed(fixture, ServerGovernance.of(deployment(), registered()))
        // Let the delay elapse first: otherwise the winner's resume legitimately re-suspends.
        Thread.sleep(DELAY_MS + 50)

        val threads = 2
        val ready = CountDownLatch(threads)
        val go = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(threads)
        val outcomes = CopyOnWriteArrayList<String>()
        try {
            repeat(threads) {
                executor.submit {
                    ready.countDown()
                    go.await()
                    val outcome = runCatching { controller.resumeWorkflow(DELAYED, runId) }
                    outcomes += outcome.fold({ "admitted" }, { it::class.simpleName ?: "failure" })
                }
            }
            ready.await()
            go.countDown()
            executor.shutdown()
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }

        // Authorization and recovery mutate nothing, so both callers reach them; only one may
        // win the admitted-resume transition, and the run executes exactly once.
        assertThat(outcomes.count { it == "admitted" }).isEqualTo(1)
        assertThat(outcomes).anyMatch { it == "WorkflowConflictException" }
        fixture.waitForStatus(DELAYED, runId, WorkflowRunStatus.COMPLETED)
        assertThat(fixture.delayedSteps).containsExactly("seed")
    }

    @Test
    fun `a governed server cannot continue a legacy run on a store owned by an ungoverned operation`() {
        val fixture = Fixture()
        val (ungoverned, runId) = startDelayed(fixture, ServerGovernance.UNSET)
        assertThat(
            runBlocking { fixture.persistenceOf(DELAYED).recoverGovernedRun(DELAYED, runId) },
        ).isNull()

        // Mixed store ownership (issue #416): the store was claimed by the ungoverned
        // operation, so a governed controller sharing it is rejected before it can touch
        // the legacy run.
        val governed = fixture.controller(ServerGovernance.of(deployment(), registered()))
        Thread.sleep(DELAY_MS + 50)
        assertThrows<WorkflowConflictException> { governed.resumeWorkflow(DELAYED, runId) }

        // The rejected attempt leaves the legacy run unchanged...
        assertThat(fixture.runStore.get(DELAYED, runId).status).isEqualTo(WorkflowRunStatus.DELAYED)
        assertThat(fixture.delayedSteps).isEmpty()

        // ...and its original ungoverned controller can still continue it.
        ungoverned.resumeWorkflow(DELAYED, runId)
        fixture.waitForStatus(DELAYED, runId, WorkflowRunStatus.COMPLETED)
        assertThat(fixture.delayedSteps).containsExactly("seed")
    }

    // ─── Configuration ──────────────────────────────────────────────────────────

    @Test
    fun `an ungoverned server stays byte-identical and partial configuration fails closed`() {
        assertThat(
            serverGovernanceFrom(
                properties =
                    ServerGovernanceProperties(
                        workloadId = null,
                        configurationId = null,
                        configurationVersion = null,
                        environmentId = null,
                        deploymentId = null,
                    ),
                authority = null,
            ),
        ).isSameAs(ServerGovernance.UNSET)

        // Partial configuration is a typo, not a choice: starting ungoverned would silently
        // strip attribution from every run of this server.
        assertThrows<IllegalArgumentException> {
            serverGovernanceFrom(
                properties =
                    ServerGovernanceProperties(
                        workloadId = "claims",
                        configurationId = null,
                        configurationVersion = null,
                        environmentId = "production",
                        deploymentId = DEPLOYMENT,
                    ),
                authority = registered(),
            )
        }

        // Governed configuration without an authoritative registration source cannot be trusted.
        assertThrows<IllegalStateException> {
            serverGovernanceFrom(
                properties =
                    ServerGovernanceProperties(
                        workloadId = "claims",
                        configurationId = "claims-prod",
                        configurationVersion = CONFIG_VERSION,
                        environmentId = "production",
                        deploymentId = DEPLOYMENT,
                    ),
                authority = null,
            )
        }
    }

    // ─── #416 deployment-isolation regression tests (RED phase) ─────────────────
    // These tests demonstrate the defect described in issue #416: a WorkflowRunStore
    // shared across deployments does NOT isolate idempotency or run access by
    // deployment identity. They are expected to FAIL until the isolation mechanism
    // is implemented (TASK 05c). Do not "fix" them by weakening the assertions.

    @Test
    fun `a conflicting deployment cannot replay an idempotency key from a shared run store`() {
        val fixture = Fixture()
        val controllerA = fixture.controller(ServerGovernance.of(deployment(), registered()))
        val first = controllerA.runWorkflow(FAST, "seed", idempotencyKey = "shared-key")
        fixture.waitForStatus(FAST, first.workflowId, WorkflowRunStatus.COMPLETED)

        // Deployment B shares the same store. The conflicting deployment must be
        // rejected before it can receive deployment A's run identity or result.
        val controllerB =
            fixture.controller(
                ServerGovernance.of(deployment(deploymentId = "eu-central-frankfurt-01"), registered()),
            )
        assertThrows<WorkflowConflictException> {
            controllerB.runWorkflow(FAST, "seed", idempotencyKey = "shared-key")
        }

        // A's original run is unchanged and executed exactly once.
        assertThat(fixture.runStore.get(FAST, first.workflowId).status)
            .isEqualTo(WorkflowRunStatus.COMPLETED)
        assertThat(fixture.fastExecutions.get()).isEqualTo(1)
        assertThat(fixture.runStore.findByIdempotencyKey(FAST, "shared-key")?.workflowId)
            .isEqualTo(first.workflowId)
    }

    @Test
    fun `a conflicting deployment cannot directly read a governed run through a shared store`() {
        val fixture = Fixture()
        val controllerA = fixture.controller(ServerGovernance.of(deployment(), registered()))
        val run = controllerA.runWorkflow(FAST, "seed", idempotencyKey = null)
        fixture.waitForStatus(FAST, run.workflowId, WorkflowRunStatus.COMPLETED)

        // Deployment B knows the run id but belongs to a different deployment.
        // Direct access must be rejected before any run data is returned, and must
        // not depend on an idempotency-key collision.
        val controllerB =
            fixture.controller(
                ServerGovernance.of(deployment(deploymentId = "eu-central-frankfurt-01"), registered()),
            )
        assertThrows<WorkflowConflictException> { controllerB.getRun(FAST, run.workflowId) }
        assertThat(fixture.runStore.get(FAST, run.workflowId).status)
            .isEqualTo(WorkflowRunStatus.COMPLETED)
    }

    @Test
    fun `an ungoverned controller cannot replay a governed idempotency key through a shared store`() {
        val fixture = Fixture()
        val controllerA = fixture.controller(ServerGovernance.of(deployment(), registered()))
        val first = controllerA.runWorkflow(FAST, "seed", idempotencyKey = "governed-key")
        fixture.waitForStatus(FAST, first.workflowId, WorkflowRunStatus.COMPLETED)

        // Manual construction WITHOUT assigning serverGovernance: the default UNSET
        // path must still be rejected when it shares a store with a governed run.
        val ungoverned =
            WorkflowController(
                registry = fixture.registry,
                runStore = fixture.runStore,
                workflowExecutionScope = fixture.scope,
                signatureVerifier = PassthroughSignatureVerifier,
            )
        assertThrows<WorkflowConflictException> {
            ungoverned.runWorkflow(FAST, "seed", idempotencyKey = "governed-key")
        }

        assertThat(fixture.runStore.get(FAST, first.workflowId).status)
            .isEqualTo(WorkflowRunStatus.COMPLETED)
        assertThat(fixture.fastExecutions.get()).isEqualTo(1)
    }

    // ─── #416 store-ownership coverage ───────────────────────────────────────────

    @Test
    fun `an ungoverned operation remains fully functional with its own store`() {
        val fixture = Fixture()
        val ungoverned = fixture.controller(ServerGovernance.UNSET)
        val first = ungoverned.runWorkflow(FAST, "seed", idempotencyKey = "plain-key")
        fixture.waitForStatus(FAST, first.workflowId, WorkflowRunStatus.COMPLETED)

        // Same-owner replay works; a second ungoverned controller on the same store works.
        val retry = ungoverned.runWorkflow(FAST, "seed", idempotencyKey = "plain-key")
        assertThat(retry.workflowId).isEqualTo(first.workflowId)
        val other = fixture.controller(ServerGovernance.UNSET)
        assertThat(other.getRun(FAST, first.workflowId).workflowId).isEqualTo(first.workflowId)
        assertThat(fixture.fastExecutions.get()).isEqualTo(1)
    }

    @Test
    fun `an ungoverned store cannot subsequently be claimed by a governed controller`() {
        val fixture = Fixture()
        val ungoverned = fixture.controller(ServerGovernance.UNSET)
        ungoverned.runWorkflow(FAST, "seed", idempotencyKey = null)

        val governed = fixture.controller(ServerGovernance.of(deployment(), registered()))
        assertThrows<WorkflowConflictException> { governed.runWorkflow(FAST, "seed", idempotencyKey = null) }
        assertThrows<WorkflowConflictException> {
            governed.getRun(
                FAST,
                ungoverned.runWorkflow(FAST, "x", idempotencyKey = null).workflowId,
            )
        }
        // The ungoverned owner still functions afterwards.
        assertThat(ungoverned.listRuns(FAST, offset = 0, limit = 10).runs).isNotEmpty
    }

    @Test
    fun `competing deployment bindings cannot both succeed on one store`() {
        val fixture = Fixture()
        // Two independently valid governed deployments, each registered on its own authority.
        // The store is fresh and unassigned; no controller touches it before the race, so this
        // exercises concurrent initial ownership establishment rather than sequential rejection.
        val identityA = deployment()
        val identityB = deployment(deploymentId = "eu-central-frankfurt-01")
        val a = fixture.controller(ServerGovernance.of(identityA, registered(identityA)))
        val b = fixture.controller(ServerGovernance.of(identityB, registered(identityB)))
        val threads = 2
        val ready = CountDownLatch(threads)
        val go = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(threads)
        val outcomes = java.util.Collections.synchronizedList(mutableListOf<String>())
        val failures = CopyOnWriteArrayList<Throwable>()
        // Each racer uses a distinct idempotency key so the ownership race is isolated from
        // run-creation collision; the only conflict may come from store ownership.
        val keyA = "race-key-a"
        val keyB = "race-key-b"
        val winnerLabel =
            java.util.concurrent.atomic
                .AtomicReference("")
        try {
            listOf(a to "a", b to "b").forEach { (controller, label) ->
                executor.submit {
                    ready.countDown()
                    go.await()
                    try {
                        val key = if (label == "a") keyA else keyB
                        controller.runWorkflow(FAST, "race", idempotencyKey = key)
                        winnerLabel.set(label)
                        outcomes += "owned"
                    } catch (expected: WorkflowConflictException) {
                        outcomes += "rejected"
                    } catch (unexpected: Throwable) {
                        failures += unexpected
                        outcomes += "rejected"
                    }
                }
            }
            ready.await()
            go.countDown()
            executor.shutdown()
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }
        // Propagate any unexpected thread failure instead of masking it as a rejection.
        assertThat(failures).isEmpty()
        // Exactly one deployment establishes ownership of the fresh store; the other is rejected.
        assertThat(outcomes.count { it == "owned" }).isEqualTo(1)
        assertThat(outcomes.count { it == "rejected" }).isEqualTo(1)
        // Wait for the winning run to reach a terminal state before the execution assertion.
        val winnerKey = if (winnerLabel.get() == "a") keyA else keyB
        val winnerRunId = fixture.runStore.findByIdempotencyKey(FAST, winnerKey)!!.workflowId
        fixture.waitForStatus(FAST, winnerRunId, WorkflowRunStatus.COMPLETED)
        // Exactly one run record and exactly one execution.
        assertThat(fixture.runStore.list(FAST, offset = 0, limit = 50)).hasSize(1)
        assertThat(fixture.fastExecutions.get()).isEqualTo(1)
        // The losing deployment remains rejected even after the winner has completed.
        val loser = if (winnerLabel.get() == "a") b else a
        assertThrows<WorkflowConflictException> {
            loser.runWorkflow(FAST, "race", idempotencyKey = "race-key-loser")
        }
    }

    @Test
    fun `a governed controller cannot adopt a store that already holds unattributed records`() {
        val fixture = Fixture()
        // Populate the store directly, without any controller access, so ownership is never
        // assigned and no deployment can be implied by the seeding.
        fixture.runStore.create(FAST, "pre-existing", definitionVersion = "1.0.0", idempotencyKey = null)
        val recordsBefore = fixture.runStore.list(FAST, offset = 0, limit = 50)
        assertThat(recordsBefore).hasSize(1)

        // No controller has touched the store yet; ownership is still unassigned.
        // A governed controller attempting its first access must be rejected, not adopt the records.
        val governed = fixture.controller(ServerGovernance.of(deployment(), registered()))
        assertThrows<WorkflowConflictException> {
            governed.runWorkflow(FAST, "intruder", idempotencyKey = null)
        }
        assertThrows<WorkflowConflictException> {
            governed.getRun(FAST, "pre-existing")
        }

        // The rejected assignment left ownership unassigned and the existing records unchanged.
        val recordsAfter = fixture.runStore.list(FAST, offset = 0, limit = 50)
        assertThat(recordsAfter).hasSize(recordsBefore.size)
        assertThat(recordsAfter.map { it.workflowId }).containsExactlyInAnyOrderElementsOf(
            recordsBefore.map { it.workflowId },
        )

        // A subsequent legitimate ungoverned access still succeeds: the store was not claimed
        // by the rejected governed attempt and remains usable by an ungoverned operation.
        val ungoverned = fixture.controller(ServerGovernance.UNSET)
        ungoverned.getRun(FAST, "pre-existing")
        assertThat(ungoverned.listRuns(FAST, offset = 0, limit = 10).runs).hasSize(1)
    }

    @Test
    fun `a conflicting binding leaves the original owner and its records unchanged`() {
        val fixture = Fixture()
        val a = fixture.controller(ServerGovernance.of(deployment(), registered()))
        val run = a.runWorkflow(FAST, "seed", idempotencyKey = "owner-key")
        fixture.waitForStatus(FAST, run.workflowId, WorkflowRunStatus.COMPLETED)
        val before = a.getRun(FAST, run.workflowId)

        val b =
            fixture.controller(
                ServerGovernance.of(deployment(deploymentId = "eu-central-frankfurt-01"), registered()),
            )
        // Multiple conflicting operations: replay, direct read, list, cancel, SSE.
        assertThrows<WorkflowConflictException> { b.runWorkflow(FAST, "seed", idempotencyKey = "owner-key") }
        assertThrows<WorkflowConflictException> { b.getRun(FAST, run.workflowId) }
        assertThrows<WorkflowConflictException> { b.listRuns(FAST, offset = 0, limit = 10) }
        assertThrows<WorkflowConflictException> { b.cancelRun(FAST, run.workflowId) }
        assertThrows<WorkflowConflictException> { b.getRunEvents(FAST, run.workflowId, since = null) }

        // A's records are byte-identical to before the conflict.
        val after = a.getRun(FAST, run.workflowId)
        assertThat(after.workflowId).isEqualTo(before.workflowId)
        assertThat(after.status).isEqualTo(before.status)
        assertThat(fixture.runStore.findByIdempotencyKey(FAST, "owner-key")?.workflowId)
            .isEqualTo(run.workflowId)
        assertThat(fixture.fastExecutions.get()).isEqualTo(1)
    }
}
