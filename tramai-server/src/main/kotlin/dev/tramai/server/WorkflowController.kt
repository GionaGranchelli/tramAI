package dev.tramai.server

import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.observation.event.RuntimeEvents
import dev.tramai.orchestration.GovernedRun
import dev.tramai.orchestration.NoOpWorkflowObserver
import dev.tramai.orchestration.WorkflowContext
import dev.tramai.orchestration.WorkflowObserver
import dev.tramai.orchestration.WorkflowPersistence
import dev.tramai.orchestration.WorkflowResumeException
import dev.tramai.orchestration.WorkflowSuspendedException
import dev.tramai.orchestration.recoverGovernedRun
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID

@RestController
class WorkflowController(
    private val registry: WorkflowRegistry,
    private val runStore: WorkflowRunStore,
    private val workflowExecutionScope: CoroutineScope,
    private val signatureVerifier: WebhookSignatureVerifier,
) {
    private val logger = LoggerFactory.getLogger(WorkflowController::class.java)

    /**
     * Additive wiring seam (0.7.1d): the governed deployment this server instance runs as.
     *
     * Deliberately NOT a constructor parameter: the public constructor stays exactly as it
     * was, and an ungoverned server (the default) behaves as before. Assigned by
     * [ServerConfiguration] when governed configuration is present.
     */
    @Autowired(required = false)
    internal var serverGovernance: ServerGovernance = ServerGovernance.UNSET

    private fun requireStoreOwnership(
        governance: ServerGovernance,
        allowLegacyContinuation: Boolean = false,
    ) {
        runStore.requireOwnership(governance.configuredIdentity, allowLegacyContinuation)
    }

    private fun <T> withStoreOwnership(
        governance: ServerGovernance,
        allowLegacyContinuation: Boolean = false,
        operation: () -> T,
    ): T = runStore.withOwnership(governance.configuredIdentity, allowLegacyContinuation, operation)

    @GetMapping("/workflows")
    fun listWorkflows(): List<Map<String, String>> = registry.list().map { mapOf("name" to it.workflow.name) }

    @PostMapping("/workflows/{name}/run")
    fun runWorkflow(
        @PathVariable name: String,
        @RequestBody body: String,
        @RequestHeader("Idempotency-Key", required = false) idempotencyKey: String?,
    ): WorkflowRunResponse {
        val governance = serverGovernance
        requireStoreOwnership(governance)
        val entry = registry.get(name)
        val initialState = decodeInitialState(entry, body)
        return startWorkflow(entry, initialState, idempotencyKey, governance)
    }

    @PostMapping("/webhooks/{name}")
    fun receiveWebhook(
        @PathVariable name: String,
        @RequestBody body: String,
        @RequestHeader("X-Hub-Signature-256", required = false) signature: String?,
        @RequestHeader("X-GitHub-Delivery", required = false) deliveryId: String?,
    ): ResponseEntity<WorkflowRunResponse> {
        val governance = serverGovernance
        requireStoreOwnership(governance)
        val entry = registry.get(name)
        val payloadSize = body.toByteArray(UTF_8).size
        logger.info(
            "Received webhook for workflow '{}' source={} size={} bytes",
            entry.workflow.name,
            signatureVerifier.name,
            payloadSize,
        )
        val headers = mapOf("X-Hub-Signature-256" to (signature ?: ""))
        if (!signatureVerifier.verify(body, headers)) {
            throw InvalidWebhookSignatureException("Webhook signature is invalid")
        }
        val initialState = decodeInitialState(entry, body)
        val running = startWorkflow(entry, initialState, idempotencyKey = deliveryId, governance = governance)
        logger.info(
            "Started workflow '{}' from webhook source={} workflowId={} size={} bytes",
            entry.workflow.name,
            signatureVerifier.name,
            running.workflowId,
            payloadSize,
        )
        return ResponseEntity.accepted().body(running)
    }

    @PostMapping("/workflows/{name}/runs/{id}/resume")
    fun resumeWorkflow(
        @PathVariable name: String,
        @PathVariable id: String,
    ): WorkflowRunResponse {
        val governance = serverGovernance
        requireStoreOwnership(governance, allowLegacyContinuation = true)
        val entry = registry.get(name)
        val persistence = persistenceOrConflict(entry, id)
        // Read-only preconditions, in this order, BEFORE any mutable step: the run must be
        // resumable at all, attribution is recovered from its own checkpoint, and the
        // configured deployment must be entitled to continue it. An unauthorized resume must
        // not be able to move another run out of DELAYED — or change any state at all.
        withStoreOwnership(governance, allowLegacyContinuation = true) {
            runStore.requireResumable(entry.workflow.name, id)
        }
        val governedRun = recoverPersistedGovernedRun(entry, persistence, id)
        governance.authorizeContinuation(governedRun?.identity?.deployment)

        val running =
            withStoreOwnership(governance, allowLegacyContinuation = true) {
                runStore.markResuming(entry.workflow.name, id).toResponse()
            }
        val job =
            workflowExecutionScope.launch(start = CoroutineStart.LAZY) {
                executeResumeSafely(
                    entry = entry,
                    workflowId = id,
                    persistence = persistence,
                    governedRun = governedRun,
                )
            }
        runStore.attachExecution(entry.workflow.name, id, job)
        job.start()
        return running
    }

    /**
     * Recovers the identity persisted with this run (null for a legacy run).
     *
     * ponytail: blocking bridge — the resume endpoint is not suspend and its ABI is public;
     * recovery is a single checkpoint read.
     */
    private fun recoverPersistedGovernedRun(
        entry: WorkflowEntry<*, *>,
        persistence: WorkflowPersistence<*>,
        workflowId: String,
    ): GovernedRun? {
        @Suppress("UNCHECKED_CAST")
        val typedPersistence = persistence as WorkflowPersistence<Any?>
        return runBlocking { typedPersistence.recoverGovernedRun(entry.workflow.name, workflowId) }
    }

    @GetMapping("/workflows/{name}/runs")
    fun listRuns(
        @PathVariable name: String,
        @RequestParam(defaultValue = "0") offset: Int,
        @RequestParam(defaultValue = "50") limit: Int,
    ): WorkflowRunPage {
        registry.get(name)
        require(offset >= 0) { "offset must be greater than or equal to zero" }
        require(limit in 1..200) { "limit must be between 1 and 200" }
        requireStoreOwnership(serverGovernance)
        val runs =
            withStoreOwnership(serverGovernance) {
                runStore.list(name, offset, limit).map(WorkflowRunRecord::toSummary)
            }
        return WorkflowRunPage(
            workflowName = name,
            offset = offset,
            limit = limit,
            runs = runs,
        )
    }

    @GetMapping("/workflows/{name}/runs/{id}")
    fun getRun(
        @PathVariable name: String,
        @PathVariable id: String,
    ): WorkflowRunDetail {
        registry.get(name)
        requireStoreOwnership(serverGovernance)
        return withStoreOwnership(serverGovernance) { runStore.get(name, id).toDetail() }
    }

    @DeleteMapping("/workflows/{name}/runs/{id}")
    fun cancelRun(
        @PathVariable name: String,
        @PathVariable id: String,
    ): ResponseEntity<WorkflowRunResponse> {
        registry.get(name)
        requireStoreOwnership(serverGovernance)
        val cancelled = withStoreOwnership(serverGovernance) { runStore.cancel(name, id) }
        return ResponseEntity
            .accepted()
            .body(cancelled.toResponse())
    }

    @GetMapping("/workflows/{name}/runs/{id}/events")
    fun getRunEvents(
        @PathVariable name: String,
        @PathVariable id: String,
        @RequestHeader("Last-Event-ID", required = false) since: String?,
    ): SseEmitter {
        registry.get(name)
        requireStoreOwnership(serverGovernance)
        val emitter = SseEmitter(-1L)
        return withStoreOwnership(serverGovernance) {
            runStore.registerSseEmitter(
                workflowName = name,
                workflowId = id,
                emitter = emitter,
                since = since?.toLongOrNull(),
            )
            emitter
        }
    }

    @GetMapping("/openapi.json")
    fun openApi(): Map<String, Any> {
        val paths =
            registry
                .list()
                .flatMap { entry ->
                    val workflowPath = "/workflows/${entry.workflow.name}"
                    listOf(
                        "$workflowPath/run" to mapOf("post" to operation("Start ${entry.workflow.name} workflow")),
                        "/webhooks/${entry.workflow.name}" to mapOf("post" to operation("Trigger ${entry.workflow.name} webhook")),
                        "$workflowPath/runs" to mapOf("get" to operation("List ${entry.workflow.name} runs")),
                        "$workflowPath/runs/{id}" to
                            mapOf(
                                "get" to operation("Inspect ${entry.workflow.name} run"),
                                "delete" to operation("Cancel ${entry.workflow.name} run"),
                            ),
                        "$workflowPath/runs/{id}/resume" to
                            mapOf(
                                "post" to
                                    operation(
                                        "Resume ${entry.workflow.name} " +
                                            "run",
                                    ),
                            ),
                    )
                }.toMap()
        return mapOf(
            "openapi" to "3.1.0",
            "info" to
                mapOf(
                    "title" to "Tramai Workflow Server",
                    "version" to VERSION,
                ),
            "paths" to paths,
        )
    }

    private fun startWorkflow(
        entry: WorkflowEntry<*, *>,
        initialState: Any?,
        idempotencyKey: String?,
        governance: ServerGovernance,
    ): WorkflowRunResponse {
        requireStoreOwnership(governance)
        // 1. Idempotency first: an existing run wins. No admission lookup, no new run id.
        withStoreOwnership(governance) {
            runStore.findByIdempotencyKey(entry.workflow.name, idempotencyKey)
        }?.let { return it.toResponse() }

        // 2. Authorize the NEW execution against the authoritative registration, BEFORE any
        //    run record exists, so a rejected deployment creates nothing at all.
        // ponytail: blocking bridge — this endpoint is not suspend and its ABI is public; the
        // check is one indexed lookup. Make the endpoint suspend if the request path ever
        // becomes hot enough for that to matter.
        val governedDeployment = runBlocking { governance.authorizeNewRun() }

        val workflowId = UUID.randomUUID().toString()
        val creation =
            withStoreOwnership(governance) {
                runStore.getOrCreate(
                    workflowName = entry.workflow.name,
                    workflowId = workflowId,
                    definitionVersion = entry.workflow.definitionVersion,
                    idempotencyKey = idempotencyKey,
                )
            }
        return if (creation.created) {
            admitGovernedRun(entry, workflowId, initialState, governedDeployment)
        } else {
            // Another identical request won the race: return its run and launch nothing.
            creation.record.toResponse()
        }
    }

    /** Launches an admitted run and returns the run record the caller sees. */
    private fun admitGovernedRun(
        entry: WorkflowEntry<*, *>,
        workflowId: String,
        initialState: Any?,
        governedDeployment: WorkloadDeploymentIdentity?,
    ): WorkflowRunResponse {
        // One canonical identity, established exactly once: the run id IS the RunId.
        val governedRun =
            governedDeployment?.let { deployment ->
                GovernedRun(
                    context = WorkflowContext(workflowId = workflowId),
                    identity = GovernedRunIdentity(deployment = deployment, runId = RunId(workflowId)),
                )
            }
        runStore.event(entry.workflow.name, workflowId, RuntimeEvents.WORKFLOW_RUNNING.name, status = WorkflowRunStatus.RUNNING)
        val running = runStore.get(entry.workflow.name, workflowId).toResponse()
        val job =
            workflowExecutionScope.launch(start = CoroutineStart.LAZY) {
                executeRunSafely(
                    entry = entry,
                    workflowId = workflowId,
                    initialState = initialState,
                    governedRun = governedRun,
                )
            }
        runStore.attachExecution(entry.workflow.name, workflowId, job)
        job.start()
        return running
    }

    private fun decodeInitialState(
        entry: WorkflowEntry<*, *>,
        body: String,
    ): Any? =
        try {
            entry.decodeState(body)
        } catch (error: Throwable) {
            throw BadWorkflowRequestException("Workflow '${entry.workflow.name}' state JSON is invalid", error)
        }

    private suspend fun executeRunSafely(
        entry: WorkflowEntry<*, *>,
        workflowId: String,
        initialState: Any?,
        governedRun: GovernedRun?,
    ) {
        @Suppress("UNCHECKED_CAST")
        val typedEntry = entry as WorkflowEntry<Any?, Any?>
        val persistence = entry.persistenceFactory(workflowId)
        val observer = ServerWorkflowObserver(runStore, workflowId)
        try {
            val result =
                if (governedRun == null) {
                    typedEntry.run(
                        initialState = initialState,
                        context = WorkflowContext(workflowId = workflowId),
                        observer = observer,
                        persistence = persistence,
                    )
                } else {
                    typedEntry.run(
                        initialState = initialState,
                        run = governedRun,
                        observer = observer,
                        persistence = persistence,
                    )
                }
            runStore.complete(entry.workflow.name, workflowId, result)
        } catch (suspended: WorkflowSuspendedException) {
            runStore.fail(entry.workflow.name, workflowId, suspended, WorkflowRunStatus.DELAYED)
        } catch (_: CancellationException) {
            if (runStore.get(entry.workflow.name, workflowId).status != WorkflowRunStatus.CANCELLED) {
                throw CancellationException("Workflow '${entry.workflow.name}' run '$workflowId' was cancelled")
            }
        } catch (error: Throwable) {
            runStore.fail(entry.workflow.name, workflowId, error)
        }
    }

    private suspend fun executeResumeSafely(
        entry: WorkflowEntry<*, *>,
        workflowId: String,
        @Suppress("UNCHECKED_CAST")
        persistence: WorkflowPersistence<*>,
        governedRun: GovernedRun?,
    ) {
        val observer = ServerWorkflowObserver(runStore, workflowId)

        @Suppress("UNCHECKED_CAST")
        val typedEntry = entry as WorkflowEntry<Any?, Any?>

        @Suppress("UNCHECKED_CAST")
        val typedPersistence = persistence as WorkflowPersistence<Any?>
        try {
            // The identity was recovered from this run's own checkpoint and authorized before
            // the resume was admitted; it is never re-derived here.
            val result =
                if (governedRun == null) {
                    typedEntry.resume(
                        context = WorkflowContext(workflowId = workflowId),
                        observer = observer,
                        persistence = typedPersistence,
                    )
                } else {
                    typedEntry.resume(
                        run = governedRun,
                        observer = observer,
                        persistence = typedPersistence,
                    )
                }
            runStore.complete(entry.workflow.name, workflowId, result)
        } catch (suspended: WorkflowSuspendedException) {
            runStore.fail(entry.workflow.name, workflowId, suspended, WorkflowRunStatus.DELAYED)
        } catch (_: CancellationException) {
            if (runStore.get(entry.workflow.name, workflowId).status != WorkflowRunStatus.CANCELLED) {
                throw CancellationException("Workflow '${entry.workflow.name}' run '$workflowId' was cancelled")
            }
        } catch (error: Throwable) {
            runStore.fail(entry.workflow.name, workflowId, error)
        }
    }

    private fun <S, R> persistenceOrConflict(
        entry: WorkflowEntry<S, R>,
        workflowId: String,
    ): WorkflowPersistence<S> =
        entry.persistenceFactory(workflowId)
            ?: throw WorkflowConflictException(
                "Workflow '${entry.workflow.name}' has no persistence configured; resume requires WorkflowPersistence",
            )

    private fun operation(summary: String): Map<String, Any> =
        mapOf(
            "summary" to summary,
            "responses" to
                mapOf(
                    "200" to mapOf("description" to "OK"),
                    "400" to mapOf("description" to "Problem Details"),
                ),
        )
}

data class WorkflowRunResponse(
    val workflowId: String,
    val status: String,
    val definitionVersion: String,
    val result: Any? = null,
)

data class WorkflowRunPage(
    val workflowName: String,
    val offset: Int,
    val limit: Int,
    val runs: List<WorkflowRunSummary>,
)

data class WorkflowRunSummary(
    val workflowId: String,
    val status: String,
    val definitionVersion: String,
    val currentStep: String?,
)

data class WorkflowRunDetail(
    val workflowId: String,
    val status: String,
    val definitionVersion: String,
    val currentStep: String?,
    val history: List<WorkflowRunEvent>,
    val result: Any?,
    val error: String?,
)

class BadWorkflowRequestException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

class WorkflowConflictException(
    message: String,
) : RuntimeException(message)

class InvalidWebhookSignatureException(
    message: String,
) : RuntimeException(message)

@RestControllerAdvice
class WorkflowErrorHandler {
    private val logger = LoggerFactory.getLogger(WorkflowErrorHandler::class.java)

    @ExceptionHandler(BadWorkflowRequestException::class, IllegalArgumentException::class)
    fun badRequest(error: RuntimeException): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.BAD_REQUEST, ERROR_INVALID_REQUEST, error.message ?: "Request is invalid")

    @ExceptionHandler(HandlerMethodValidationException::class)
    fun validation(error: HandlerMethodValidationException): ResponseEntity<ProblemDetail> =
        problem(
            HttpStatus.BAD_REQUEST,
            ERROR_INVALID_REQUEST,
            error.allErrors
                .mapNotNull { it.defaultMessage?.takeIf(String::isNotBlank) }
                .ifEmpty { listOf(error.message ?: "Request is invalid") }
                .joinToString("; "),
        )

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun argumentTypeMismatch(error: MethodArgumentTypeMismatchException): ResponseEntity<ProblemDetail> =
        problem(
            HttpStatus.BAD_REQUEST,
            ERROR_INVALID_REQUEST,
            "Parameter '${error.name}' has an invalid value",
        )

    @ExceptionHandler(WorkflowNotRegisteredException::class, WorkflowRunNotFoundException::class, WorkflowResumeException::class)
    fun notFound(error: RuntimeException): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.NOT_FOUND, "Workflow resource not found", error.message ?: "Workflow resource was not found")

    @ExceptionHandler(WorkflowConflictException::class)
    fun conflict(error: WorkflowConflictException): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.CONFLICT, "Workflow conflict", error.message ?: "Workflow request conflicts with current state")

    @ExceptionHandler(InvalidWebhookSignatureException::class)
    fun unauthorized(error: InvalidWebhookSignatureException): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.UNAUTHORIZED, "Invalid webhook signature", error.message ?: "Webhook signature is invalid")

    @ExceptionHandler(RequestBodyTooLargeException::class)
    fun payloadTooLarge(error: RequestBodyTooLargeException): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.PAYLOAD_TOO_LARGE, "Request body too large", error.message ?: "Request body is too large")

    @ExceptionHandler(Throwable::class)
    fun unexpected(error: Throwable): ResponseEntity<ProblemDetail> {
        logger.error("Unexpected workflow server error", error)
        return problem(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Workflow execution failed",
            "Workflow execution failed unexpectedly",
        )
    }

    private fun problem(
        status: HttpStatus,
        title: String,
        detail: String,
    ): ResponseEntity<ProblemDetail> {
        val problem = ProblemDetail.forStatusAndDetail(status, detail)
        problem.type = URI.create("https://tramai.dev/problems/${status.value()}")
        problem.title = title
        return ResponseEntity.status(status).body(problem)
    }
}

private class ServerWorkflowObserver(
    private val runStore: WorkflowRunStore,
    private val workflowId: String,
) : WorkflowObserver by NoOpWorkflowObserver {
    override fun onWorkflowStarted(
        workflowName: String,
        context: WorkflowContext,
    ) {
        runStore.event(workflowName, workflowId, RuntimeEvents.WORKFLOW_STARTED.name, status = WorkflowRunStatus.RUNNING)
    }

    override fun onWorkflowEvent(
        workflowName: String,
        name: String,
        attributes: Map<String, Any?>,
        context: WorkflowContext,
    ) {
        runStore.event(workflowName, workflowId, name)
    }

    override fun onStepStarted(
        workflowName: String,
        stepName: String,
        context: WorkflowContext,
    ) {
        runStore.event(workflowName, workflowId, RuntimeEvents.STEP_STARTED.name, stepName, WorkflowRunStatus.RUNNING)
    }

    override fun onStepCompleted(
        workflowName: String,
        stepName: String,
        context: WorkflowContext,
    ) {
        runStore.event(workflowName, workflowId, RuntimeEvents.STEP_COMPLETED.name, stepName, WorkflowRunStatus.RUNNING)
    }

    override fun onStepFailed(
        workflowName: String,
        stepName: String,
        error: Throwable,
        context: WorkflowContext,
    ) {
        runStore.event(workflowName, workflowId, RuntimeEvents.STEP_FAILED.name, stepName)
    }

    override fun onWorkflowCompleted(
        workflowName: String,
        context: WorkflowContext,
    ) {
        runStore.event(workflowName, workflowId, RuntimeEvents.WORKFLOW_COMPLETED.name)
    }

    override fun onWorkflowFailed(
        workflowName: String,
        error: Throwable,
        context: WorkflowContext,
    ) {
        runStore.event(workflowName, workflowId, RuntimeEvents.WORKFLOW_FAILED.name)
    }
}

private fun WorkflowRunRecord.toResponse(): WorkflowRunResponse =
    WorkflowRunResponse(
        workflowId = workflowId,
        status = status.wireName,
        definitionVersion = definitionVersion,
        result = result,
    )

private fun WorkflowRunRecord.toSummary(): WorkflowRunSummary =
    WorkflowRunSummary(
        workflowId = workflowId,
        status = status.wireName,
        definitionVersion = definitionVersion,
        currentStep = currentStep,
    )

private fun WorkflowRunRecord.toDetail(): WorkflowRunDetail =
    WorkflowRunDetail(
        workflowId = workflowId,
        status = status.wireName,
        definitionVersion = definitionVersion,
        currentStep = currentStep,
        history = history,
        result = result,
        error = error,
    )

/** @see WorkflowController */
private const val VERSION = "0.2.0"

/** @see WorkflowController */
private const val ERROR_INVALID_REQUEST = "Invalid workflow request"
