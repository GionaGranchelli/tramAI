package dev.tramai.dashboard

import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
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

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import(DashboardAutoConfiguration::class)
    open class TestDashboardWebConfig {
        @Bean
        fun objectMapper(): ObjectMapper = ObjectMapper()
    }
}
