package dev.tramai.sovereign

import dev.tramai.security.ProviderRoutingConfiguration
import dev.tramai.security.ProviderTrustZone
import dev.tramai.security.governance.NamedTrustZone
import dev.tramai.security.governance.ProviderDeployment
import dev.tramai.security.governance.TrustZoneName
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import kotlin.test.Test

class GovernedRoutingConfigurationTest {
    private fun profile() =
        SovereignProfileConfiguration(
            allowedModels = setOf("model"),
            allowedProviders = setOf("provider"),
            providerZones = mapOf("provider" to ProviderTrustZone.GLOBAL_CLOUD),
        )

    @Test
    fun `missing authority leaves governed routes unavailable`() {
        val routing = profile().toPolicyConfiguration().providerRouting
        assertThat(routing.workloadZones).isEmpty()
        assertThat(routing.providerDeployments).isEmpty()
        assertThat(routing.allowedZonePairs).isEmpty()
    }

    @Test
    fun `configured deployment cannot contradict provider zone`() {
        val profile = profile()
        profile.governedRouting =
            ProviderRoutingConfiguration(
                providerDeployments =
                    mapOf(
                        "provider" to
                            ProviderDeployment(
                                deploymentId = "deployment",
                                providerId = "provider",
                                trustZone = NamedTrustZone(TrustZoneName("local"), ProviderTrustZone.LOCAL),
                            ),
                    ),
            )
        assertThatThrownBy { profile.toPolicyConfiguration() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("configured provider trust zone")
    }
}
