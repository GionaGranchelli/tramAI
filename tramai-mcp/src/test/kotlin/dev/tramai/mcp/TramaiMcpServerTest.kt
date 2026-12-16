package dev.tramai.mcp

import com.fasterxml.jackson.databind.ObjectMapper
import dev.tramai.controlplane.ConfigurationFingerprint
import dev.tramai.controlplane.InMemoryWorkloadRegistrationStore
import dev.tramai.controlplane.WorkloadRegistrationAuthority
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
import dev.tramai.orchestration.workflow
import dev.tramai.server.TramaiServerApplication
import dev.tramai.server.WebhookSignatureVerifier
import dev.tramai.server.WorkflowController
import dev.tramai.server.WorkflowRegistration
import dev.tramai.server.WorkflowRegistry
import dev.tramai.server.WorkflowRunStore
import dev.tramai.structured.JacksonStructuredOutputHandler
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StdioClientTransport
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.io.PipedInputStream
import java.io.PipedOutputStream
import javax.sql.DataSource
import kotlin.reflect.KClass

@SpringBootTest(
    classes = [
        TramaiServerApplication::class,
        TramaiMcpAutoConfiguration::class,
        TramaiMcpServerTest.TestWorkflowConfiguration::class,
    ],
    properties = [
        "tramai.mcp.stdio.enabled=false",
        "tramai.mcp.sse.enabled=false",
    ],
)
@AutoConfigureMockMvc
class TramaiMcpServerTest
    @Autowired
    constructor(
        private val server: TramaiMcpServer,
        private val mockMvc: MockMvc,
        private val objectMapper: ObjectMapper,
    ) {
        @Test
        fun `mcp client discovers tools and list_workflows tool works`() {
            runBlocking {
                val clientToServer = PipedOutputStream()
                val serverInput = PipedInputStream(clientToServer)
                val serverToClient = PipedOutputStream()
                val clientInput = PipedInputStream(serverToClient)

                server.sdkServer().createSession(
                    StdioServerTransport(
                        serverInput.asSource().buffered(),
                        serverToClient.asSink().buffered(),
                    ),
                )

                val client =
                    Client(
                        clientInfo =
                            Implementation(
                                name = "tramai-mcp-test-client",
                                version = "1.0.0",
                            ),
                    )

                client.connect(
                    StdioClientTransport(
                        input = clientInput.asSource().buffered(),
                        output = clientToServer.asSink().buffered(),
                    ),
                )

                val tools = client.listTools().tools
                assertThat(tools.map { it.name }).contains(
                    "list_workflows",
                    "run_workflow",
                    "resume_workflow",
                    "get_workflow_status",
                )

                val workflows = client.callTool("list_workflows", emptyMap())
                assertThat(workflows.structuredContent.toString()).contains("invoice")
            }
        }

        @Test
        fun `run and get status via REST API completes workflow`() {
            val response =
                mockMvc
                    .post("/workflows/invoice/run") {
                        contentType = MediaType.APPLICATION_JSON
                        content = """{"invoiceId":"inv-mcp-1","amount":14}"""
                    }.andExpect {
                        status { isOk() }
                        jsonPath("$.workflowId") { exists() }
                        jsonPath("$.status") { value("running") }
                    }.andReturn()
                    .response
                    .contentAsString

            val workflowId = objectMapper.readTree(response).get("workflowId").asText()

            waitForStatus("invoice", workflowId, "completed")

            mockMvc
                .get("/workflows/invoice/runs/$workflowId")
                .andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("completed") }
                    jsonPath("$.result.invoiceId") { value("inv-mcp-1") }
                    jsonPath("$.result.accepted") { value(true) }
                }
        }

        private fun waitForStatus(
            workflowName: String,
            workflowId: String,
            expectedStatus: String,
        ) {
            repeat(100) {
                val response =
                    mockMvc
                        .get("/workflows/$workflowName/runs/$workflowId")
                        .andExpect { status { isOk() } }
                        .andReturn()
                        .response
                        .contentAsString
                if (objectMapper.readTree(response).get("status").asText() == expectedStatus) {
                    return
                }
                Thread.sleep(50)
            }
            error("Workflow '$workflowName' run '$workflowId' did not reach status '$expectedStatus'")
        }

        @TestConfiguration(proxyBeanMethods = false)
        class TestWorkflowConfiguration {
            @Bean
            fun dataSource(): DataSource {
                val dataSource = org.h2.jdbcx.JdbcDataSource()
                dataSource.setURL("jdbc:h2:mem:tramai-mcp;DB_CLOSE_DELAY=-1")
                dataSource.user = "sa"
                dataSource.password = ""
                return dataSource
            }

            @Bean
            fun testWorkflows(objectMapper: ObjectMapper): WorkflowRegistration =
                WorkflowRegistration { registry ->
                    val store = InMemoryWorkflowCheckpointStore()
                    val codec = JsonWorkflowStateCodec(objectMapper, InvoiceState::class)
                    registry.register(
                        workflow =
                            workflow<InvoiceState>(
                                name = "invoice",
                                definitionVersion = "1.0.0",
                            ) {
                                localStep("validate") { state, _ ->
                                    state.copy(validated = true)
                                }
                            }.build { state ->
                                InvoiceResult(
                                    invoiceId = state.invoiceId,
                                    accepted = state.validated && state.amount > 0,
                                )
                            },
                        stateCodec = codec,
                        defaultPersistence = {
                            WorkflowPersistence(
                                checkpointStore = store,
                                stateCodec = codec,
                            )
                        },
                    )
                }
        }
    }

data class InvoiceState(
    val invoiceId: String,
    val amount: Int,
    val validated: Boolean = false,
)

data class InvoiceResult(
    val invoiceId: String,
    val accepted: Boolean,
)

class JsonWorkflowStateCodec<S : Any>(
    private val objectMapper: ObjectMapper,
    private val type: KClass<S>,
) : WorkflowStateCodec<S> {
    override fun encode(state: S): String = objectMapper.writeValueAsString(state)

    override fun decode(payload: String): S = objectMapper.readValue(payload, type.java)
}

// ─────────────────────────────────────────────────────────────────────────────
// Issue #416: MCP workflow-name discovery must respect run-store ownership.
//
// These tests use the real public Spring governance path (tramai.server.governed.*
// properties + a public WorkloadRegistrationAuthority bean). They do NOT touch any
// internal server declaration: the governed deployment is established through the
// Spring-managed WorkflowController, and the conflicting controller is built with the
// existing public WorkflowController constructor, leaving it ungoverned (UNSET).
// ─────────────────────────────────────────────────────────────────────────────

@SpringBootTest(
    classes = [
        TramaiServerApplication::class,
        TramaiMcpAutoConfiguration::class,
        McpGovernedDiscoveryTest.GovernedWorkflowConfiguration::class,
        McpGovernedDiscoveryTest.GovernedAuthorityConfiguration::class,
    ],
    properties = [
        "tramai.mcp.stdio.enabled=false",
        "tramai.mcp.sse.enabled=false",
        "tramai.server.governed.workload-id=mcp-claims",
        "tramai.server.governed.configuration-id=mcp-claims-prod",
        "tramai.server.governed.configuration-version=1.0.0",
        "tramai.server.governed.environment-id=production",
        "tramai.server.governed.deployment-id=deployment-a",
    ],
)
class McpGovernedDiscoveryTest
    @Autowired
    constructor(
        private val workflowController: WorkflowController,
        private val runStore: WorkflowRunStore,
        private val registry: WorkflowRegistry,
        private val objectMapper: ObjectMapper,
    ) {
        private fun identity(deploymentId: String): WorkloadDeploymentIdentity =
            WorkloadDeploymentIdentity(
                workloadId = WorkloadId("mcp-claims"),
                configuration =
                    WorkloadConfigurationIdentity(
                        id = ConfigurationId("mcp-claims-prod"),
                        version = ConfigurationVersion("1.0.0"),
                    ),
                environmentId = EnvironmentId("production"),
                deploymentId = DeploymentId(deploymentId),
            )

        private fun passthroughVerifier(): WebhookSignatureVerifier =
            object : WebhookSignatureVerifier {
                override val name: String = "passthrough"

                override fun verify(
                    payload: String,
                    headers: Map<String, String>,
                ): Boolean = true
            }

        // A second, ungoverned controller sharing the same store, built only through the
        // existing public constructor. Its governance stays at the default UNSET.
        private fun ungovernedHandlers(): McpToolHandlers =
            McpToolHandlers(
                registry = registry,
                runStore = runStore,
                workflowController =
                    WorkflowController(
                        registry = registry,
                        runStore = runStore,
                        workflowExecutionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
                        signatureVerifier = passthroughVerifier(),
                    ),
                objectMapper = objectMapper,
                structuredOutputHandler = JacksonStructuredOutputHandler(objectMapper),
            )

        @Test
        fun `the Spring-managed controller operates as the configured governed deployment`() {
            val run =
                workflowController.runWorkflow(
                    name = "governed-invoice",
                    body = "\"inv-416-gov\"",
                    idempotencyKey = "k-gov",
                )
            assertThat(run.workflowId).isNotBlank()
            assertThat(run.status).isNotBlank()
            // The governed run is readable by its owning (governed) controller.
            val detail = workflowController.getRun(name = "governed-invoice", id = run.workflowId)
            assertThat(detail.workflowId).isEqualTo(run.workflowId)
        }

        @Test
        fun `an ungoverned controller cannot read the governed store through getRun`() {
            val run =
                workflowController.runWorkflow(
                    name = "governed-invoice",
                    body = "\"inv-416-direct\"",
                    idempotencyKey = "k-direct",
                )
            val handlers = ungovernedHandlers()
            // The conflict must surface as an ownership conflict, not a lookup miss, and must
            // not disclose the run's existence or its result.
            val error =
                org.junit.jupiter.api.Assertions.assertThrows(ToolExecutionException::class.java) {
                    handlers.getWorkflowStatus(workflowId = run.workflowId, workflowName = null)
                }
            assertThat(error.errorType).isEqualTo("conflict")
            assertThat(error.message).doesNotContain(run.workflowId)
        }

        @Test
        fun `mcp status discovery without a name is rejected for a run owned by another deployment`() {
            val run =
                workflowController.runWorkflow(
                    name = "governed-invoice",
                    body = "\"inv-416-status\"",
                    idempotencyKey = "k-status",
                )
            val handlers = ungovernedHandlers()
            val existing =
                org.junit.jupiter.api.Assertions.assertThrows(ToolExecutionException::class.java) {
                    handlers.getWorkflowStatus(workflowId = run.workflowId, workflowName = null)
                }
            val missing =
                org.junit.jupiter.api.Assertions.assertThrows(ToolExecutionException::class.java) {
                    handlers.getWorkflowStatus(workflowId = "no-such-run-416", workflowName = null)
                }
            // Existing and nonexistent runs must produce equivalent conflict responses: the
            // unauthorized caller learns nothing about run existence.
            assertThat(existing.errorType).isEqualTo("conflict")
            assertThat(missing.errorType).isEqualTo("conflict")
            assertThat(existing.message).doesNotContain(run.workflowId)
            assertThat(missing.message).doesNotContain("no-such-run-416")
        }

        @Test
        fun `mcp resume discovery without a name is rejected for a run owned by another deployment`() {
            val run =
                workflowController.runWorkflow(
                    name = "governed-invoice",
                    body = "\"inv-416-resume\"",
                    idempotencyKey = "k-resume",
                )
            val handlers = ungovernedHandlers()
            val error =
                org.junit.jupiter.api.Assertions.assertThrows(ToolExecutionException::class.java) {
                    handlers.resumeWorkflow(workflowId = run.workflowId, workflowName = null)
                }
            assertThat(error.errorType).isEqualTo("conflict")
            assertThat(error.message).doesNotContain(run.workflowId)
        }

        @Test
        fun `authorized discovery still resolves a governed run through the owning controller`() {
            val run =
                workflowController.runWorkflow(
                    name = "governed-invoice",
                    body = "\"inv-416-ok\"",
                    idempotencyKey = "k-ok",
                )
            // The Spring-managed (governed) controller's handlers resolve discovery normally.
            val handlers =
                McpToolHandlers(
                    registry = registry,
                    runStore = runStore,
                    workflowController = workflowController,
                    objectMapper = objectMapper,
                    structuredOutputHandler = JacksonStructuredOutputHandler(objectMapper),
                )
            val status = handlers.getWorkflowStatus(workflowId = run.workflowId, workflowName = null)
            assertThat(status.toString()).contains(run.workflowId)
        }

        @Test
        fun `authorized discovery of a nonexistent run reports not_found, not an internal error`() {
            // The owning (governed) controller's handlers, discovering by id only.
            val handlers =
                McpToolHandlers(
                    registry = registry,
                    runStore = runStore,
                    workflowController = workflowController,
                    objectMapper = objectMapper,
                    structuredOutputHandler = JacksonStructuredOutputHandler(objectMapper),
                )
            // A genuine lookup miss must keep the resolver's "not_found" errorType; the
            // expanded catch boundary must not remap it to "internal_error".
            val statusError =
                org.junit.jupiter.api.Assertions.assertThrows(ToolExecutionException::class.java) {
                    handlers.getWorkflowStatus(workflowId = "no-such-run-416", workflowName = null)
                }
            assertThat(statusError.errorType).isEqualTo("not_found")

            val resumeError =
                org.junit.jupiter.api.Assertions.assertThrows(ToolExecutionException::class.java) {
                    handlers.resumeWorkflow(workflowId = "no-such-run-416", workflowName = null)
                }
            assertThat(resumeError.errorType).isEqualTo("not_found")
        }

        @TestConfiguration(proxyBeanMethods = false)
        class GovernedWorkflowConfiguration {
            @Bean
            fun governedWorkflows(
                @Suppress("UNUSED_PARAMETER") objectMapper: ObjectMapper,
            ): WorkflowRegistration =
                WorkflowRegistration { registry ->
                    registry.register(
                        workflow =
                            workflow<String>(name = "governed-invoice", definitionVersion = "1.0.0") {
                                localStep("count") { state, _ -> "$state-done" }
                            }.build { it },
                        stateCodec = GovernedStringStateCodec,
                        defaultPersistence = {
                            WorkflowPersistence(
                                checkpointStore = InMemoryWorkflowCheckpointStore(),
                                stateCodec = GovernedStringStateCodec,
                                deleteCheckpointOnCompletion = false,
                            )
                        },
                    )
                }
        }

        @TestConfiguration(proxyBeanMethods = false)
        class GovernedAuthorityConfiguration {
            @Bean
            fun governedAuthority(): WorkloadRegistrationAuthority {
                val store = InMemoryWorkloadRegistrationStore()
                val authority = WorkloadRegistrationAuthority(store)
                val identity =
                    WorkloadDeploymentIdentity(
                        workloadId = WorkloadId("mcp-claims"),
                        configuration =
                            WorkloadConfigurationIdentity(
                                id = ConfigurationId("mcp-claims-prod"),
                                version = ConfigurationVersion("1.0.0"),
                            ),
                        environmentId = EnvironmentId("production"),
                        deploymentId = DeploymentId("deployment-a"),
                    )
                runBlocking {
                    val outcome =
                        authority.register(
                            identity = identity,
                            configurationFingerprint = ConfigurationFingerprint("fp-mcp-claims-prod-1"),
                            metadata = WorkloadMetadata(owner = "team-mcp", purpose = "mcp governed discovery"),
                        )
                    check(
                        outcome is dev.tramai.controlplane.RegisterOutcome.Created ||
                            outcome is dev.tramai.controlplane.RegisterOutcome.AlreadyRegistered,
                    ) {
                        "governed registration failed: $outcome"
                    }
                }
                return authority
            }
        }
    }

private object GovernedStringStateCodec : WorkflowStateCodec<String> {
    override fun encode(state: String): String = state

    override fun decode(payload: String): String = payload
}
