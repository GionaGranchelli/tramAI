package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.operator.OperatorPrincipal
import dev.tramai.orchestration.BoundedWorkflowCheckpointCatalog
import dev.tramai.orchestration.InMemoryWorkflowCheckpointStore
import dev.tramai.orchestration.JdbcWorkflowCheckpointStore
import dev.tramai.orchestration.WorkflowCheckpoint
import dev.tramai.orchestration.WorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowCheckpointPage
import dev.tramai.orchestration.WorkflowCheckpointPageQuery
import dev.tramai.orchestration.WorkflowCheckpointStore
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpStatus
import java.time.Instant
import javax.sql.DataSource

class CheckpointCatalogWiringTest {
    private val runner =
        ApplicationContextRunner().withConfiguration(
            AutoConfigurations.of(
                ApprovalControlPlaneRestAutoConfiguration.OrchestrationObservabilityAutoConfiguration::class.java,
            ),
        )

    private val authority =
        OperatorAuthority(
            OperatorPrincipal(
                "operator",
                "issuer",
                Instant.parse("2026-01-01T00:00:00Z"),
                setOf(OperatorCapability.INSPECT_GOVERNANCE),
            ),
        )

    @Test
    fun `jdbc checkpoint store declared as its interface is a single catalog`() {
        runner.withUserConfiguration(JdbcStoreConfig::class.java).run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).hasSingleBean(WorkflowCheckpointStore::class.java)
            assertThat(ctx).hasSingleBean(WorkflowCheckpointCatalog::class.java)
            assertThat(ctx.getBean(WorkflowCheckpointCatalog::class.java))
                .isSameAs(ctx.getBean(WorkflowCheckpointStore::class.java))
                .isInstanceOf(JdbcWorkflowCheckpointStore::class.java)
        }
    }

    @Test
    fun `in memory default exposes exactly one store and catalog`() {
        runner.run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).hasSingleBean(WorkflowCheckpointStore::class.java)
            assertThat(ctx).hasSingleBean(WorkflowCheckpointCatalog::class.java)
            assertThat(ctx.getBean(WorkflowCheckpointCatalog::class.java))
                .isSameAs(ctx.getBean(WorkflowCheckpointStore::class.java))
                .isInstanceOf(InMemoryWorkflowCheckpointStore::class.java)
        }
    }

    @Test
    fun `host provided catalog overrides the store catalog`() {
        runner.withUserConfiguration(CatalogOverrideConfig::class.java).run { ctx ->
            assertThat(ctx).hasNotFailed()
            val response = ctx.getBean(RunExplorerRestController::class.java).listRuns(null, null, 50, authority)
            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
            assertThat((response.body as RunExplorerResponse).runs.map { it.workflowRunId }).containsExactly("host-run")
        }
    }

    @Test
    fun `custom non catalog checkpoint store does not fabricate an empty catalog`() {
        runner.withUserConfiguration(CustomStoreConfig::class.java).run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).hasSingleBean(WorkflowCheckpointStore::class.java)
            assertThat(ctx).doesNotHaveBean(WorkflowCheckpointCatalog::class.java)
            val response = ctx.getBean(RunExplorerRestController::class.java).listRuns(null, null, 50, authority)
            assertThat(response.statusCode).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
        }
    }

    @Test
    fun `explicit primary host catalog is selected over another host catalog`() {
        runner.withUserConfiguration(PrimaryCatalogConfig::class.java).run { ctx ->
            assertThat(ctx).hasNotFailed()
            val response = ctx.getBean(RunExplorerRestController::class.java).listRuns(null, null, 50, authority)
            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
            assertThat((response.body as RunExplorerResponse).runs.map { it.workflowRunId }).containsExactly("primary")
        }
    }

    @Test
    fun `explicit primary catalog that is also a checkpoint store is honored`() {
        runner.withUserConfiguration(PrimaryStoreCatalogConfig::class.java).run { ctx ->
            assertThat(ctx).hasNotFailed()
            val response = ctx.getBean(RunExplorerRestController::class.java).listRuns(null, null, 50, authority)
            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
            val runIds = (response.body as RunExplorerResponse).runs.map { it.workflowRunId }
            assertThat(runIds).containsExactly("primary-store")
        }
    }

    @Test
    fun `multiple host catalogs fail closed rather than choosing one`() {
        runner.withUserConfiguration(AmbiguousCatalogConfig::class.java).run { ctx ->
            assertThat(ctx).hasNotFailed()
            val response = ctx.getBean(RunExplorerRestController::class.java).listRuns(null, null, 50, authority)
            assertThat(response.statusCode).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
        }
    }

    @Configuration(proxyBeanMethods = false)
    class JdbcStoreConfig {
        @Bean
        fun jdbcStore(): WorkflowCheckpointStore = JdbcWorkflowCheckpointStore(mock(DataSource::class.java))
    }

    @Configuration(proxyBeanMethods = false)
    class CatalogOverrideConfig {
        @Bean
        fun hostCatalog(): WorkflowCheckpointCatalog = HostCatalog("host-run")
    }

    @Configuration(proxyBeanMethods = false)
    class PrimaryCatalogConfig {
        @Bean
        @Primary
        fun preferredCatalog(): WorkflowCheckpointCatalog = HostCatalog("primary")

        @Bean
        fun otherCatalog(): WorkflowCheckpointCatalog = HostCatalog("other")
    }

    @Configuration(proxyBeanMethods = false)
    class PrimaryStoreCatalogConfig {
        @Bean
        @Primary
        fun preferredStoreCatalog(): WorkflowCheckpointCatalog = HostStoreCatalog()
    }

    @Configuration(proxyBeanMethods = false)
    class AmbiguousCatalogConfig {
        @Bean
        fun firstCatalog(): WorkflowCheckpointCatalog = HostCatalog("first")

        @Bean
        fun secondCatalog(): WorkflowCheckpointCatalog = HostCatalog("second")
    }

    @Configuration(proxyBeanMethods = false)
    class CustomStoreConfig {
        @Bean
        fun customStore(): WorkflowCheckpointStore {
            val delegate = InMemoryWorkflowCheckpointStore()
            return object : WorkflowCheckpointStore by delegate {}
        }
    }

    class HostStoreCatalog :
        WorkflowCheckpointStore by InMemoryWorkflowCheckpointStore(),
        WorkflowCheckpointCatalog,
        BoundedWorkflowCheckpointCatalog {
        override suspend fun listCheckpoints(): List<WorkflowCheckpoint> = error("unbounded catalog read")

        override suspend fun findCheckpointPage(query: WorkflowCheckpointPageQuery): WorkflowCheckpointPage =
            WorkflowCheckpointPage(listOf(WorkflowCheckpoint("workflow", "primary-store", 0, 0, null, "{}")), 1)
    }

    class HostCatalog(
        private val runId: String,
    ) : WorkflowCheckpointCatalog,
        BoundedWorkflowCheckpointCatalog {
        override suspend fun listCheckpoints(): List<WorkflowCheckpoint> = error("unbounded catalog read")

        override suspend fun findCheckpointPage(query: WorkflowCheckpointPageQuery): WorkflowCheckpointPage =
            WorkflowCheckpointPage(listOf(WorkflowCheckpoint("workflow", runId, 0, 0, null, "{}")), 1)
    }
}
