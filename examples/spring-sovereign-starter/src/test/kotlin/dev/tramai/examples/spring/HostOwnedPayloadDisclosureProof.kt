package dev.tramai.examples.spring

import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.observation.attempt.AttemptPayloadRecord
import dev.tramai.core.observation.attempt.ScopedAttemptPayloadRecord
import dev.tramai.core.observation.attempt.ScopedTracePayloadStore
import dev.tramai.core.observation.attempt.TraceMessageRecord
import dev.tramai.core.observation.attempt.TracePayloadStore
import org.assertj.core.api.Assertions.assertThat
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.context.WebApplicationContext

internal data class HostOwnedPayloadDisclosureInput(
    val ctx: WebApplicationContext,
    val mockMvc: MockMvc,
    val workflowRunId: String,
    val scopeQuery: String,
    val governanceReaderToken: String,
    val payloadInspectorToken: String,
    val deploymentIdentity: WorkloadDeploymentIdentity,
)

internal object HostOwnedPayloadDisclosureProof {
    fun verify(input: HostOwnedPayloadDisclosureInput) {
        val ctx = input.ctx
        val mockMvc = input.mockMvc
        val workflowRunId = input.workflowRunId
        val scopeQuery = input.scopeQuery
        val governanceReaderToken = input.governanceReaderToken
        val payloadInspectorToken = input.payloadInspectorToken
        val deploymentIdentity = input.deploymentIdentity
        val invocationId = "inv-1"
        val payloadUrl =
            "/tramai/sovereign/governance/runs/$workflowRunId/invocations/$invocationId/attempts/0/payload?$scopeQuery"
        val payloadStore = ctx.getBean(TracePayloadStore::class.java)
        val capturedPayload =
            AttemptPayloadRecord(
                workflowRunId = workflowRunId,
                invocationId = invocationId,
                attempt = 0,
                systemPrompt = "Classify this claim. Bearer secret-release-token",
                inputMessages = listOf(TraceMessageRecord("user", "apiKey=private-release-key")),
                rawOutput = "triaged-locally",
            )

        payloadStore.recordAttemptPayload(capturedPayload)
        mockMvc.perform(get(payloadUrl)).andExpect(status().isUnauthorized)
        mockMvc
            .perform(get(payloadUrl).header("Authorization", "Bearer $governanceReaderToken"))
            .andExpect(status().isForbidden)
        mockMvc
            .perform(get(payloadUrl).header("Authorization", "Bearer $payloadInspectorToken"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.status").value("NOT_RECORDED"))

        (payloadStore as ScopedTracePayloadStore).recordScopedAttemptPayload(
            ScopedAttemptPayloadRecord(
                scope = deploymentIdentity,
                registrationVersion = 1L,
                payload = capturedPayload,
            ),
        )
        val response =
            mockMvc
                .perform(get(payloadUrl).header("Authorization", "Bearer $payloadInspectorToken"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("FOUND"))
                .andExpect(jsonPath("$.payload.redacted").value(true))
                .andReturn()
                .response.contentAsString
        assertThat(response).doesNotContain("secret-release-token", "private-release-key")
        assertThat(response).contains("[REDACTED]")
    }
}
