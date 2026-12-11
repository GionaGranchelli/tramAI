@file:Suppress("ktlint:standard:filename")

package dev.tramai.orchestration

import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.WorkflowStepAttributionSuppressionScope
import dev.tramai.core.observation.workflow.WorkflowStepExecutionIdentity
import dev.tramai.core.observation.workflow.WorkflowStepExecutionScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Parallel-specific runtime logic: bounded [coroutineScope]/[async]/[awaitAll]
 * execution with output ordering, max-parallel limits, cancellation
 * propagation, first-failure behavior, and merge timing.
 *
 * Invariants preserved:
 * - output ordering (results collected by item index);
 * - max-parallel limit semantics ([collectPendingItems] + [WorkflowLimitExceededException]);
 * - cancellation propagation (coroutineScope cancels all children);
 * - child cancellation and failure observation via [executeObservedParallelBranch];
 * - merge timing (merge runs after all branches complete);
 * - step-budget semantics ([StepCounter.beforeParallelBranch]).
 */
internal data class ParallelWorkflowStep<S, I, O>(
    override val name: String,
    val items: (S) -> Iterable<I>,
    val invoke: suspend (I) -> O,
    val merge: (S, List<O>) -> S,
) : InternalWorkflowStep<S> {
    @OptIn(ExperimentalTramaiInternalApi::class)
    override suspend fun execute(request: WorkflowStepExecutionRequest<S>): WorkflowStepExecutionResult<S> {
        val workflowName = request.workflowName
        val stepCounter = request.stepCounter
        return coroutineScope {
            val workflowName = request.workflowName
            val pendingItems =
                collectPendingItems(
                    source = items(request.state),
                    maxParallelBranches = stepCounter.stopPolicy.maxParallelBranches,
                )
            if (pendingItems == null) {
                throw WorkflowLimitExceededException(
                    "Workflow '$workflowName' exceeded maxParallelBranches=" +
                        "${stepCounter.stopPolicy.maxParallelBranches} at step '$name'",
                )
            }
            val results =
                pendingItems
                    .mapIndexed { index, item ->
                        stepCounter.beforeParallelBranch(workflowName, name, index)
                        executeBranch(index, item, request)
                    }.awaitAll()
            WorkflowStepExecutionResult.Completed(merge(request.state, results))
        }
    }

    private suspend fun CoroutineScope.executeBranch(
        index: Int,
        item: I,
        request: WorkflowStepExecutionRequest<S>,
    ): kotlinx.coroutines.Deferred<O> {
        val context = request.context
        val observer = request.observer
        val workflowName = request.workflowName
        val parent = currentCoroutineContext()[WorkflowEvidenceScope]?.evidence
        if (parent == null) {
            observer.onStepStarted(workflowName, "$name[$index]", context)
            return async {
                executeObservedParallelBranch(workflowName, name, index, item, context, observer, invoke)
            }
        }
        val branch =
            newWorkflowExecutionEvidence(
                runId = parent.runId,
                lineage =
                    WorkflowExecutionLineage(
                        parentExecutionId = parent.executionId,
                        predecessorExecutionIds = emptyList(),
                    ),
                observer = observer,
                source = request.services.observationIdentitySource,
            )
        val branchContext = branch?.let(::parallelBranchContext) ?: failedParallelBranchContext()
        withContext(branchContext) { observer.onStepStarted(workflowName, "$name[$index]", context) }
        return async(branchContext) {
            executeObservedParallelBranch(workflowName, name, index, item, context, observer, invoke)
        }
    }

    private fun parallelBranchContext(branch: WorkflowExecutionEvidence): kotlin.coroutines.CoroutineContext =
        WorkflowEvidenceScope(branch) + WorkflowStepAttributionSuppressionScope(false) +
            WorkflowStepExecutionScope(WorkflowStepExecutionIdentity(branch.runId, branch.executionId))

    private fun failedParallelBranchContext(): kotlin.coroutines.CoroutineContext =
        WorkflowEvidenceScope(null) + WorkflowStepAttributionSuppressionScope(true)
}

/**
 * Collects up to [maxParallelBranches] items from [source]. Returns null when
 * the source has more items than the limit, signalling a limit violation.
 */
private fun <I> collectPendingItems(
    source: Iterable<I>,
    maxParallelBranches: Int,
): List<I>? {
    val iterator = source.iterator()
    val pending = ArrayList<I>(maxParallelBranches)
    repeat(maxParallelBranches) {
        if (!iterator.hasNext()) {
            return pending
        }
        pending += iterator.next()
    }
    return if (iterator.hasNext()) null else pending
}
