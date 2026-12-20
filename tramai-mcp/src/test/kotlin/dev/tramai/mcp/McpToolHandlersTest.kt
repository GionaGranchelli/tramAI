package dev.tramai.mcp

import com.fasterxml.jackson.databind.ObjectMapper
import dev.tramai.orchestration.WorkflowStateCodec
import dev.tramai.orchestration.workflow
import dev.tramai.server.WorkflowConflictException
import dev.tramai.server.WorkflowController
import dev.tramai.server.WorkflowRegistry
import dev.tramai.server.WorkflowRunNotFoundException
import dev.tramai.server.WorkflowRunStore
import dev.tramai.structured.JacksonStructuredOutputHandler
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito

class McpToolHandlersTest {
    private fun handlers(controller: WorkflowController): McpToolHandlers {
        val registry = WorkflowRegistry()
        registry.register(
            workflow =
                workflow<String>(name = "mcp-test", definitionVersion = "1.0.0") {
                    localStep("identity") { state, _ -> state }
                }.build { it },
            stateCodec =
                object : WorkflowStateCodec<String> {
                    override fun encode(state: String): String = state

                    override fun decode(payload: String): String = payload
                },
        )
        val objectMapper = ObjectMapper()
        return McpToolHandlers(
            registry = registry,
            runStore = WorkflowRunStore(),
            workflowController = controller,
            objectMapper = objectMapper,
            structuredOutputHandler = JacksonStructuredOutputHandler(objectMapper),
        )
    }

    @Test
    fun `run discovery preserves store ownership conflicts`() {
        val controller = Mockito.mock(WorkflowController::class.java)
        Mockito
            .`when`(controller.getRun("mcp-test", "run-1"))
            .thenThrow(WorkflowConflictException("WorkflowRunStore belongs to another deployment"))
        val handlers = handlers(controller)

        val failure = assertThrows<ToolExecutionException> { handlers.getWorkflowStatus("run-1") }

        assertThat(failure.errorType).isEqualTo("conflict")
    }

    @Test
    fun `run discovery continues only for a genuine missing run`() {
        val controller = Mockito.mock(WorkflowController::class.java)
        Mockito
            .`when`(controller.getRun("mcp-test", "missing"))
            .thenThrow(WorkflowRunNotFoundException("mcp-test", "missing"))
        val handlers = handlers(controller)

        val failure = assertThrows<ToolExecutionException> { handlers.getWorkflowStatus("missing") }

        assertThat(failure.errorType).isEqualTo("not_found")
    }
}
