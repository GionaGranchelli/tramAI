package dev.tramai.spring.sovereign.ops.rest

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import dev.tramai.core.approval.ApprovalContinuationStore
import dev.tramai.core.approval.ApprovalStore
import dev.tramai.core.approval.gateway.ApprovalId
import dev.tramai.core.approval.gateway.ResumeToken
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.operator.OperatorPrincipal
import dev.tramai.spring.sovereign.ops.ApprovalDecisionControlPlane
import dev.tramai.spring.sovereign.ops.ApprovalResumeCommand
import dev.tramai.spring.sovereign.ops.ApprovalResumeControlPlane
import dev.tramai.spring.sovereign.ops.ApprovalResumeResult
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.core.MethodParameter
import org.springframework.http.MediaType
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import java.time.Instant

class ApprovalResumeControllerSecurityTest {
    private val objectMapper = jacksonObjectMapper()

    @Test
    fun `resume endpoint rejects caller lacking DECIDE_APPROVAL with 403 without invoking resumeControlPlane`() {
        val resumeControlPlane = mock(ApprovalResumeControlPlane::class.java)
        val readOnlyAuthority =
            OperatorAuthority(
                OperatorPrincipal(
                    subject = "governance-auditor",
                    issuer = "https://issuer.example",
                    authenticatedAt = Instant.parse("2026-06-26T08:00:00Z"),
                    capabilities = setOf(OperatorCapability.INSPECT_GOVERNANCE),
                    approverRoles = emptySet(),
                ),
            )
        val mockMvc = buildMockMvc(resumeControlPlane, readOnlyAuthority)

        mockMvc
            .perform(
                post("/tramai/sovereign/approvals/approval-1/resume")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        objectMapper.writeValueAsString(
                            ResumeRequest(
                                resumeToken = "resume-token-1",
                                resumedBy = "medical-ops-reviewer",
                            ),
                        ),
                    ),
            ).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.status").value("UNAUTHORIZED"))
            .andExpect(jsonPath("$.message").value("missing-capability"))

        Mockito.verifyNoInteractions(resumeControlPlane)
    }

    @Test
    fun `resume endpoint derives resumedBy from OperatorAuthority principal rather than request body`() {
        runBlocking {
            val resumeControlPlane = mock(ApprovalResumeControlPlane::class.java)
            val authority =
                OperatorAuthority(
                    OperatorPrincipal(
                        subject = "medical-ops-reviewer",
                        issuer = "https://issuer.example",
                        authenticatedAt = Instant.parse("2026-06-26T08:00:00Z"),
                        capabilities = setOf(OperatorCapability.DECIDE_APPROVAL),
                        approverRoles = emptySet(),
                    ),
                )
            val expectedCommand =
                ApprovalResumeCommand(
                    approvalId = ApprovalId("approval-1"),
                    resumeToken = ResumeToken("resume-token-1"),
                    resumedBy = "medical-ops-reviewer",
                )
            doReturn(
                ApprovalResumeResult.Resumed(
                    approvalId = ApprovalId("approval-1"),
                    resumedBy = "medical-ops-reviewer",
                    result = "CLAIM_PAYOUT_COMPLETED",
                ),
            ).`when`(resumeControlPlane).resume(expectedCommand)

            val mockMvc = buildMockMvc(resumeControlPlane, authority)
            mockMvc
                .perform(
                    post("/tramai/sovereign/approvals/approval-1/resume")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            objectMapper.writeValueAsString(
                                ResumeRequest(
                                    resumeToken = "resume-token-1",
                                    resumedBy = "spoofed-actor",
                                ),
                            ),
                        ),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("RESUMED"))
                .andExpect(jsonPath("$.actorId").value("medical-ops-reviewer"))

            verify(resumeControlPlane).resume(expectedCommand)
        }
    }

    private fun buildMockMvc(
        resumeControlPlane: ApprovalResumeControlPlane,
        authority: OperatorAuthority,
    ): MockMvc =
        MockMvcBuilders
            .standaloneSetup(
                ApprovalControlPlaneController(
                    decisionControlPlane = mock(ApprovalDecisionControlPlane::class.java),
                    resumeControlPlane = resumeControlPlane,
                    approvalStore = mock(ApprovalStore::class.java),
                    approvalContinuationStore = mock(ApprovalContinuationStore::class.java),
                ),
            ).setMessageConverters(MappingJackson2HttpMessageConverter(objectMapper))
            .setCustomArgumentResolvers(
                object : HandlerMethodArgumentResolver {
                    override fun supportsParameter(parameter: MethodParameter): Boolean =
                        parameter.parameterType == OperatorAuthority::class.java

                    override fun resolveArgument(
                        parameter: MethodParameter,
                        mavContainer: ModelAndViewContainer?,
                        webRequest: NativeWebRequest,
                        binderFactory: WebDataBinderFactory?,
                    ): Any = authority
                },
            ).build()
}
