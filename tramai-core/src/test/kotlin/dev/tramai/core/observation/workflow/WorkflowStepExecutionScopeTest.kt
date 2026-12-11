@file:OptIn(dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi::class)

package dev.tramai.core.observation.workflow

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import kotlin.test.Test

class WorkflowStepExecutionScopeTest {
    @Test
    fun `suppression isolates nested unidentifiable runs and restores enclosing identities`() =
        runBlocking<Unit> {
            val outer = WorkflowStepExecutionIdentity("outer", "step")
            val inner = WorkflowStepExecutionIdentity("inner", "step")
            withContext(WorkflowStepExecutionScope(outer)) {
                withContext(Dispatchers.Default + WorkflowStepAttributionSuppressionScope(true)) {
                    assertThat(WorkflowStepExecutionScope.resolve(currentCoroutineContext())).isNull()
                    assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
                    withContext(WorkflowStepAttributionSuppressionScope(false) + WorkflowStepExecutionScope(inner)) {
                        assertThat(WorkflowStepExecutionScope.resolve(currentCoroutineContext())).isEqualTo(inner)
                        assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isEqualTo(inner)
                    }
                    assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
                }
                assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isEqualTo(outer)
            }
            assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
            Unit
        }

    @Test
    fun `parallel and nested contexts keep step identities separate and restore the caller`() =
        runBlocking<Unit> {
            val parent = WorkflowStepExecutionIdentity("run", "parent")
            withContext(WorkflowStepExecutionScope(parent)) {
                val observed =
                    listOf("left", "right")
                        .map { id ->
                            async(
                                Dispatchers.Default +
                                    WorkflowStepExecutionScope(WorkflowStepExecutionIdentity("run", id)),
                            ) {
                                val coroutineIdentity = WorkflowStepExecutionScope.resolve(currentCoroutineContext())
                                val blockingIdentity =
                                    runBlocking { WorkflowStepExecutionScope.currentThreadIdentity() }
                                coroutineIdentity to blockingIdentity
                            }
                        }.awaitAll()
                assertThat(observed.map { it.first?.stepExecutionId }).containsExactly("left", "right")
                assertThat(observed.map { it.second?.stepExecutionId }).containsExactly("left", "right")
                assertThat(WorkflowStepExecutionScope.resolve(currentCoroutineContext())).isEqualTo(parent)
            }
            assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
        }

    @Test
    fun `failure and cancellation restore step attribution`() =
        runBlocking<Unit> {
            val step = WorkflowStepExecutionIdentity("run", "step")
            val failure =
                runCatching { withContext(WorkflowStepExecutionScope(step)) { error("failed") } }
                    .exceptionOrNull()
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
            assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
            val entered = CompletableDeferred<Unit>()
            val job =
                launch(WorkflowStepExecutionScope(step)) {
                    assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isEqualTo(step)
                    entered.complete(Unit)
                    awaitCancellation()
                }
            entered.await()
            job.cancelAndJoin()
            assertThat(WorkflowStepExecutionScope.currentThreadIdentity()).isNull()
        }

    @Test
    fun `blank observation identities are rejected`() {
        assertThatThrownBy { WorkflowStepExecutionIdentity("", "step") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { WorkflowStepExecutionIdentity("run", " ") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
