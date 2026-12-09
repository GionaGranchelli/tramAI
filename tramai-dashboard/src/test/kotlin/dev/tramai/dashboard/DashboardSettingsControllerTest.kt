package dev.tramai.dashboard

import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.context.support.StaticApplicationContext
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockServletContext
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc

class DashboardSettingsControllerTest {
    @Test
    fun `settings resolve relative to the dashboard under a servlet context`() {
        val controller = DashboardSettingsController(StaticApplicationContext(), ObjectMapper())
        val mvc = MockMvcBuilders.standaloneSetup(controller).build()

        val response = mvc.perform(get("/team/dashboard/tramai-settings.js").contextPath("/team")).andReturn().response

        assertThat(response.status).isEqualTo(200)
        assertThat(response.contentType).startsWith("text/javascript")
        assertThat(response.contentAsString).contains("\"apiBaseUrl\":\"/team\"")
    }

    @Test
    fun `settings resolve on root tramai-settings path and normalize slash context path`() {
        val controller = DashboardSettingsController(StaticApplicationContext(), ObjectMapper())
        val mvc = MockMvcBuilders.standaloneSetup(controller).build()

        val rootResponse = mvc.perform(get("/tramai-settings.js")).andReturn().response
        val slashBody = controller.settings(MockHttpServletRequest().apply { contextPath = "/" })

        assertThat(rootResponse.status).isEqualTo(200)
        assertThat(rootResponse.contentType).startsWith("text/javascript")
        assertThat(rootResponse.contentAsString).contains("\"apiBaseUrl\":\"\"")
        assertThat(slashBody).contains("\"apiBaseUrl\":\"\"")
    }

    @Test
    fun `dashboard auto-configuration serves settings controller ahead of static resource handler`() {
        val wac =
            AnnotationConfigWebApplicationContext().apply {
                servletContext = MockServletContext()
                register(TestDashboardWebConfig::class.java)
                refresh()
            }
        wac.use { context ->
            val mvc = MockMvcBuilders.webAppContextSetup(context).build()

            val settingsResponse = mvc.perform(get("/dashboard/tramai-settings.js")).andReturn().response
            val indexResponse = mvc.perform(get("/dashboard/index.html")).andReturn().response

            assertThat(settingsResponse.status).isEqualTo(200)
            assertThat(settingsResponse.contentType).startsWith("text/javascript")
            assertThat(settingsResponse.contentAsString).startsWith("window.__TRAMAI__ = ")
            assertThat(indexResponse.status).isEqualTo(200)
            assertThat(indexResponse.contentAsString).contains("./tramai-settings.js")
        }
    }

    @Test
    fun `settings JavaScript escapes script terminators, ampersands, and line separators in runtime strings`() {
        val malicious = "</script><script>alert('x')&y\u2028z\u2029"
        val environment =
            MockEnvironment()
                .withProperty("tramai.dashboard.auth.required", "true")
                .withProperty("tramai.dashboard.auth.provider", malicious)
        val context = StaticApplicationContext().apply { setEnvironment(environment) }
        val request = MockHttpServletRequest().apply { contextPath = "/</script>" }

        val response = DashboardSettingsController(context, ObjectMapper()).settings(request)

        assertThat(response).contains("\\u003c/script\\u003e", "\\u0026", "\\u2028", "\\u2029")
        assertThat(response).doesNotContain("</script>", "<script>", "&", "\u2028", "\u2029")
    }

    @Test
    fun `dashboard auto-configuration redirects root path and forwards trailing slash to index`() {
        val wac =
            AnnotationConfigWebApplicationContext().apply {
                servletContext = MockServletContext()
                register(TestDashboardWebConfig::class.java)
                refresh()
            }
        wac.use { context ->
            val mvc = MockMvcBuilders.webAppContextSetup(context).build()

            val rootRedirect = mvc.perform(get("/dashboard")).andReturn().response
            val contextRedirect = mvc.perform(get("/team/dashboard").contextPath("/team")).andReturn().response
            val trailingSlashForward = mvc.perform(get("/dashboard/")).andReturn().response
            val contextTrailingSlashForward =
                mvc.perform(get("/team/dashboard/").contextPath("/team")).andReturn().response

            assertThat(rootRedirect.status).isEqualTo(302)
            assertThat(rootRedirect.redirectedUrl).isEqualTo("/dashboard/")
            assertThat(contextRedirect.status).isEqualTo(302)
            assertThat(contextRedirect.redirectedUrl).isEqualTo("/team/dashboard/")
            assertThat(trailingSlashForward.status).isEqualTo(200)
            assertThat(trailingSlashForward.forwardedUrl).isEqualTo("/dashboard/index.html")
            assertThat(contextTrailingSlashForward.status).isEqualTo(200)
            assertThat(contextTrailingSlashForward.forwardedUrl).isEqualTo("/dashboard/index.html")
        }
    }

    @Test
    fun `settings infer oauth auth requirement when sovereign operator security is enabled`() {
        val environment =
            MockEnvironment()
                .withProperty("tramai.sovereign.ops.security.enabled", "true")
        val context = StaticApplicationContext().apply { setEnvironment(environment) }

        val response = DashboardSettingsController(context, ObjectMapper()).settings(MockHttpServletRequest())
        val auth = parseSettingsJson(response).path("auth")

        assertThat(auth.path("required").asBoolean()).isTrue()
        assertThat(auth.path("provider").asText()).isEqualTo("oauth")
    }

    @Test
    fun `explicit dashboard auth property overrides sovereign operator security default`() {
        val environment =
            MockEnvironment()
                .withProperty("tramai.sovereign.ops.security.enabled", "true")
                .withProperty("tramai.dashboard.auth.required", "false")
        val context = StaticApplicationContext().apply { setEnvironment(environment) }

        val response = DashboardSettingsController(context, ObjectMapper()).settings(MockHttpServletRequest())
        val auth = parseSettingsJson(response).path("auth")

        assertThat(auth.path("required").asBoolean()).isFalse()
        assertThat(auth.path("provider").asText()).isEqualTo("none")
    }

    @Test
    fun `settings fall back to custom provider when auth is required without sovereign security or security beans`() {
        val environment =
            MockEnvironment()
                .withProperty("tramai.dashboard.auth.required", "true")
                .withProperty("tramai.sovereign.ops.security.enabled", "false")
        val context = StaticApplicationContext().apply { setEnvironment(environment) }

        val response = DashboardSettingsController(context, ObjectMapper()).settings(MockHttpServletRequest())
        val auth = parseSettingsJson(response).path("auth")

        assertThat(auth.path("required").asBoolean()).isTrue()
        assertThat(auth.path("provider").asText()).isEqualTo("custom")
    }

    @Test
    fun `dashboard auto-configuration attaches nosniff, frame, and no-store headers`() {
        val wac =
            AnnotationConfigWebApplicationContext().apply {
                servletContext = MockServletContext()
                register(TestDashboardWebConfig::class.java)
                refresh()
            }
        wac.use { context ->
            val mvc = MockMvcBuilders.webAppContextSetup(context).build()

            listOf("/dashboard/tramai-settings.js", "/tramai-settings.js", "/dashboard/index.html").forEach { path ->
                val response = mvc.perform(get(path)).andReturn().response
                assertThat(response.status).isEqualTo(200)
                assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff")
                assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY")
                assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store")
            }
        }
    }

    @Test
    fun `dashboard auto-configuration backs off in non-web application contexts`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DashboardAutoConfiguration::class.java))
            .withBean(ObjectMapper::class.java)
            .run { context ->
                assertThat(context).doesNotHaveBean(DashboardAutoConfiguration::class.java)
                assertThat(context).doesNotHaveBean(DashboardSettingsController::class.java)
            }

        WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DashboardAutoConfiguration::class.java))
            .withBean(ObjectMapper::class.java)
            .run { context ->
                assertThat(context).hasSingleBean(DashboardAutoConfiguration::class.java)
                assertThat(context).hasSingleBean(DashboardSettingsController::class.java)
            }
    }

    private fun parseSettingsJson(scriptBody: String) =
        ObjectMapper().readTree(
            scriptBody
                .also {
                    assertThat(it).startsWith("window.__TRAMAI__ = ")
                    assertThat(it).endsWith(";")
                }.removePrefix("window.__TRAMAI__ = ")
                .removeSuffix(";"),
        )

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import(DashboardAutoConfiguration::class)
    open class TestDashboardWebConfig {
        @Bean
        fun objectMapper(): ObjectMapper = ObjectMapper()
    }
}
