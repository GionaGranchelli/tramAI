package dev.tramai.spring.sovereign.ops.rest.security

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/**
 * Fail-closed configuration behaviour (0.7.6c): incomplete security configuration must stop the
 * application, and the boundary must be off unless an operator turns it on.
 */
class OperatorAuthenticationConfigurationTest {
    private companion object {
        const val APPROVAL_BASE = "/tramai/sovereign/approvals"
    }

    private fun properties() =
        OperatorSecurityProperties().apply {
            enabled = true
            issuer = "https://idp.example/"
            audience = "tramai-control-plane"
            jwkSetUri = "https://idp.example/jwks"
        }

    @Test
    fun `a complete configuration passes`() {
        requireOperatorConfiguration(properties(), APPROVAL_BASE)
    }

    @Test
    fun `a missing JWKS URI is a startup failure`() {
        val incomplete = properties().apply { jwkSetUri = "" }

        assertThatThrownBy { requireOperatorConfiguration(incomplete, APPROVAL_BASE) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("tramai-operator-authentication-incomplete-configuration")
            .hasMessageContaining("jwk-set-uri")
    }

    @Test
    fun `a missing issuer or audience is a startup failure naming every missing value`() {
        val incomplete =
            properties().apply {
                issuer = ""
                audience = " "
            }

        assertThatThrownBy { requireOperatorConfiguration(incomplete, APPROVAL_BASE) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("issuer")
            .hasMessageContaining("audience")
    }

    @Test
    fun `moving the control plane outside the protected paths is a startup failure`() {
        assertThatThrownBy { requireOperatorConfiguration(properties(), "/ops/approvals") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("tramai-operator-authentication-unprotected-control-plane")
            .hasMessageContaining("/ops/approvals")
    }

    @Test
    fun `an empty protected-path list is a startup failure, not an open boundary`() {
        val empty = properties().apply { protectedPaths = emptyList() }

        assertThatThrownBy { requireOperatorConfiguration(empty, APPROVAL_BASE) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("tramai-operator-authentication-unprotected-control-plane")
    }

    @Test
    fun `a pattern that covers the base path but not its children is a startup failure`() {
        val narrow = properties().apply { protectedPaths = listOf("/tramai/sovereign") }

        assertThatThrownBy { requireOperatorConfiguration(narrow, APPROVAL_BASE) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("tramai-operator-authentication-unprotected-control-plane")
    }

    @Test
    fun `effective protected paths include governance and cancellation routes regardless of configured paths`() {
        val emptyPaths = emptyList<String>()
        val approvalOnly = listOf("/tramai/sovereign/approvals/**")
        val narrowProbe = listOf("/tramai/sovereign/workflows/probe-wf-*/runs/probe-run-*/cancel")

        assertThat(effectiveProtectedPaths(emptyPaths))
            .containsExactly(
                GOVERNANCE_INSPECTION_ROUTE_PATTERN,
                WORKFLOW_CANCELLATION_ROUTE_PATTERN,
                CONTROL_PLANE_WORKLOAD_ROUTE_PATTERN,
                "/tramai/sovereign/runs/**",
            )
        assertThat(effectiveProtectedPaths(approvalOnly))
            .containsExactly(
                "/tramai/sovereign/approvals/**",
                GOVERNANCE_INSPECTION_ROUTE_PATTERN,
                WORKFLOW_CANCELLATION_ROUTE_PATTERN,
                CONTROL_PLANE_WORKLOAD_ROUTE_PATTERN,
                "/tramai/sovereign/runs/**",
            )
        assertThat(effectiveProtectedPaths(narrowProbe))
            .containsExactly(
                "/tramai/sovereign/workflows/probe-wf-*/runs/probe-run-*/cancel",
                GOVERNANCE_INSPECTION_ROUTE_PATTERN,
                WORKFLOW_CANCELLATION_ROUTE_PATTERN,
                CONTROL_PLANE_WORKLOAD_ROUTE_PATTERN,
                "/tramai/sovereign/runs/**",
            )
    }

    @Test
    fun `protected-paths covering approvals passes startup`() {
        val approvalOnly = properties().apply { protectedPaths = listOf("/tramai/sovereign/approvals/**") }
        requireOperatorConfiguration(approvalOnly, APPROVAL_BASE)
    }

    @Test
    fun `protected-paths explicitly covering both approvals and workflow cancellation passes`() {
        val multiPath =
            properties().apply {
                protectedPaths =
                    listOf(
                        "/tramai/sovereign/approvals/**",
                        "/tramai/sovereign/workflows/**",
                    )
            }

        requireOperatorConfiguration(multiPath, APPROVAL_BASE)
    }

    @Test
    fun `the boundary is disabled unless explicitly enabled`() {
        assertThat(OperatorSecurityProperties().enabled).isFalse()
    }
}
