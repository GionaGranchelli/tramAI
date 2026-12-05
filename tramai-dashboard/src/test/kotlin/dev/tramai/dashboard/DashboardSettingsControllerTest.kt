package dev.tramai.dashboard

import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.support.StaticApplicationContext
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class DashboardSettingsControllerTest {
    @Test
    fun `settings resolve relative to the dashboard under a servlet context`() {
        val controller = DashboardSettingsController(StaticApplicationContext(), ObjectMapper())
        val mvc = MockMvcBuilders.standaloneSetup(controller).build()

        val response = mvc.perform(get("/team/dashboard/tramai-settings.js").contextPath("/team")).andReturn().response

        assertThat(response.status).isEqualTo(200)
        assertThat(response.contentAsString).contains("\"apiBaseUrl\":\"/team\"")
    }

    @Test
    fun `settings JavaScript escapes script terminators and line separators in runtime strings`() {
        val malicious = "</script><script>alert('x')</script>\u2028"
        val environment =
            MockEnvironment()
                .withProperty("tramai.dashboard.auth.required", "true")
                .withProperty("tramai.dashboard.auth.provider", malicious)
        val context = StaticApplicationContext().apply { setEnvironment(environment) }
        val request = MockHttpServletRequest().apply { contextPath = "/</script>" }

        val response = DashboardSettingsController(context, ObjectMapper()).settings(request)

        assertThat(response).contains("\\u003c/script\\u003e", "\\u2028")
        assertThat(response).doesNotContain("</script>", "<script>")
    }
}
