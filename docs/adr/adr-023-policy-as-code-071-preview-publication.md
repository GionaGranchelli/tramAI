# ADR-023: Authorize Preview/Experimental Publication Scope for Policy-as-Code in TramAI 0.7.1

- **Status:** **ACCEPTED** (explicit owner PAC publication approval granted for `R071-07`)
- **Date:** 2027-01-02
- **Task:** `R071-06` / `R071-07`
- **Amends:** [ADR-022](./adr-022-policy-as-code-constraint-library.md)
- **Related:** [0.7.1 Release Scope](../roadmap/releases/0.7.1/RELEASE-SCOPE.md), [Release Compatibility Policy](../reference/release-compatibility-policy.md), [R071-06 Qualification Report](../roadmap/releases/0.7.1/POLICY-AS-CODE-QUALIFICATION.md)

---

## Context

[ADR-022](./adr-022-policy-as-code-constraint-library.md) established `:tramai-policy` (PAC-1–PAC-3) and `:tramai-policy-runtime` (PAC-4) as `internal_only` modules excluded from publication and `tramai-bom` during the `0.7.0` release line.

The `0.7.1`–`0.8.0` incremental roadmap (`R071-01`) designates Policy as Code for declarative provider-input governance as the primary new consumer capability in `0.7.1`, subject to technical qualification (`R071-06`) and explicit owner PAC publication approval (`R071-07`). `R071-06` / `R071-06A` / `R071-06B` completed technical qualification on `54b5111382b31611bfe13070a3f4d2f71f1d98b3` (merged via PR #703 at `802ec6787d93966d40b0f03953d692769244e577`) with a **GO (Option A)** recommendation. On 2027-01-02, the repository owner explicitly accepted Option A and authorized `ADR-023` and `R071-07` publication/BOM enrollment.

Historical acceptance records in `ADR-022` remain untouched.

## Approved Classification & `0.7.1` Enrollment

| Module | Prior Catalog (`ADR-022`) | Approved `0.7.1` Enrollment (`R071-07`) | Derived BOM Enrollment |
| :--- | :--- | :--- | :--- |
| `:tramai-policy` | `maturity: preview`, `apiStability: preview`, `internal_only` | `public` / `published` / `included` (`preview`) | Enrolled in `tramai-bom` (`preview`) |
| `:tramai-policy-runtime` | `maturity: experimental`, `apiStability: experimental`, `internal_only` | `public` / `published` / `included` (`experimental`) | Enrolled in `tramai-bom` (`experimental`) |

This ADR authorizes publication eligibility and `tramai-bom` enrollment in `R071-07`; remote Maven Central release publication remains separately gated by `R071-08` (consumer experience), `R071-09` (integrated qualification), and explicit owner release approval in `R071-10`.

## Decision

Pursuant to explicit owner PAC publication approval in `R071-07`:

1. **Supported public API (`105` + `6` BCV `.api` types):**
   - **`:tramai-policy` (`105` BCV types in `tramai-policy/api/tramai-policy.api`):**
     - *Application developer API:* `dev.tramai.policy.model.*`, `dev.tramai.policy.identity.*`, `dev.tramai.policy.expression.*`, `dev.tramai.policy.dsl.*`, `dev.tramai.policy.serialization.PolicyJsonCodec` (`encode`, `decode`, `canonicalBytes`), `dev.tramai.policy.serialization.PolicyCodecException`, `dev.tramai.policy.evaluation.PolicyEvaluationResult` (and `ResolvedPolicyConstraint`, `ResolvedDeny`, `ResolvedObligation`, `ResolvedRequireMinimization`, `ResolvedPolicyValue`, `EvaluationDiagnostic`, `EvaluationFailureCode`, `FactResolutionCode`, `PolicyTruthValue`).
     - *Host / integration API:* `dev.tramai.policy.schema.*`, `dev.tramai.policy.schema.factory.PolicySchemaFactory`, `dev.tramai.policy.facts.*` (`TrustedFactSnapshot.fromAuthenticatedHost`, `FactObservation`, `PolicyFactValue`), `dev.tramai.policy.validation.*` (`TrustedSchemaPolicyValidator`, `ValidatedPolicy`, `TrustedSchemaResolver`, `TrustedCapabilityView`, `PolicyValidationResult`, `PolicyValidationDiagnostic`, `ValidationDiagnosticCode`, `DiagnosticSeverity`, `PolicyValidator`), and `dev.tramai.policy.evaluation.TrustedPolicyEvaluator` / `PolicyEvaluator`.
   - **`:tramai-policy-runtime` (`6` BCV types in `tramai-policy-runtime/api/tramai-policy-runtime.api`):**
     - `PolicyBackedProviderMinimizationPolicy`
     - `PolicyBindingException`
     - `ProviderInputPolicyInstallationKt` (`installProviderInputPolicy`)
     - `ProviderInputRuntimeMapping`
     - `ProviderInputRuntimeMapping.ObligationCatalogueEntry`
     - `ProviderInputRuntimeSchema`

2. **Kotlin and Java support boundaries & unsupported JVM-visible implementation details:**
   - **Kotlin consumers:** Compiler-enforced `internal` visibility blocks access to `59` `internal` types/file facades (`18` `*Kt` file facades + `41` internal types) in `:tramai-policy` and `3` `internal` types/file facades (`1` `*Kt` file facade + `2` internal types) in `:tramai-policy-runtime`, as well as `fromValidation` and `*$tramai_policy` builder members.
   - **Java consumers:** `PolicySchemaFactory.create(...)` and `TrustedFactSnapshot.fromAuthenticatedHost(...)` are `@JvmStatic` and are invoked directly on the class from Java. `ProviderInputPolicyInstallationKt.installProviderInputPolicy(...)` and object `.INSTANCE` singletons (`ProviderInputRuntimeSchema.INSTANCE`, `ProviderInputRuntimeMapping.INSTANCE`) are accessed via standard Kotlin JVM entry points. `ValidatedPolicy` 3-arg constructor is `private`, the 4-arg `DefaultConstructorMarker` constructor is `ACC_SYNTHETIC` (rejected by `javac`), and `ValidatedPolicy.Companion.fromValidation$tramai_policy` is `@JvmSynthetic` (not resolved by `javac`).
   - **Explicitly unsupported JVM-visible implementation details:** Kotlin compiles `internal` declarations to `public` JVM classes/members (`dev.tramai.policy.internal.*`, `evaluation`/`serialization`/`validation` internal helpers, `ProviderInputCapabilityViewFactory*`, `ProviderInputRuntimeFactSnapshotFactory`, and mangled `*$tramai_policy` DSL builder getters). Java source can reference these at the JVM level, but they are excluded from `.api` dumps and carry **zero** compatibility guarantees.
   - **Trusted-invariant boundaries:** `TrustedFactSnapshot`'s 4-arg public constructor leaves `authenticatedFactIds` empty (`isSourceAuthenticated == false`); only `fromAuthenticatedHost(...)` authenticates fact sources.

3. **Compatibility and migration obligations (`release-compatibility-policy.md`):**
   - Neither module carries `stable` binary compatibility guarantees in `0.7.1`.
   - Per [`release-compatibility-policy.md`](../reference/release-compatibility-policy.md), every applicable `preview` or `experimental` API dump change (including additive changes) requires an exact hash-bound `ACTIVE` entry in `config/quality/api-migrations.yml` matching the target release version.

4. **Dependency direction & supported installation lifecycle:**
   - `:tramai-policy` retains zero production dependencies on other TramAI modules (`kotlin-stdlib` only).
   - `:tramai-policy-runtime` depends only on `:tramai-policy` and `:tramai-security` (which carries `:tramai-core`).
   - `:tramai-core`, `:tramai-security`, and `:tramai-engine` retain zero production dependencies on either policy module.
   - `installProviderInputPolicy(routing, base, definition, scope, minimizers, clock)` is the sole supported installation path. It requires an explicitly governed `ProviderRoutingConfiguration` (`enabled = true`, non-empty `workloadZones`, `providerDeployments`, and `allowedZonePairs`).
   - **Configuration copy lifecycle:** `withMinimization` mutates `ProviderRoutingConfiguration` in place; `ProviderRoutingConfiguration.copy(...)` does **not** preserve `minimizationPolicy` or `minimizers`. Hosts must perform any `.copy(...)` calls before calling `installProviderInputPolicy(...)`.

5. **Experimental runtime scope & evidence limitations:**
   - **Host-managed tenant scope:** `ProviderMinimizationPolicy.resolve(DataClassification, ProviderDeployment)` receives no workload or tenant identity; the host must install each adapter only on the routing configuration matching its `PolicyScopeRef`.
   - **Coarse refusal attribution (PAC-4 Decision `D04`):** `MinimizationRequirement.MissingOrDenied` maps to `ReleaseRefusal.MISSING_RELEASE_POLICY`. Runtime evidence does not emit policy ID, digest, rule ID, or distinguish PAC denial from indeterminate/failed evaluation or missing policy.

6. **Established roadmap commitments vs. proposed future maturity criteria:**
   - *Established `0.7.1`–`0.8.0` roadmap commitments (`R071-01`):* Published-artifact consumer verification in `R071-08`; rule/digest-level refusal attribution and expanded Policy-as-Code runtime evolution in `0.7.2`+.
   - *Proposed future maturity criteria (for `0.7.2`+ promotion beyond `experimental`):* Rule- and digest-level refusal attribution, mutation-ratchet enrollment in `config/quality/test-quality.yml`, and multi-release API stability evidence.

## Consequences

- Preserves backward compatibility for `0.7.0` consumers who do not adopt Policy as Code.
- Enrolls `:tramai-policy` (`preview`) and `:tramai-policy-runtime` (`experimental`) for `0.7.1` publication and `tramai-bom` inclusion in `R071-07`, unblocking `R071-08` published-artifact consumer verification.
- Does **not** authorize remote Maven Central release publication or tagging on its own; `R071-08`, `R071-09`, and explicit owner release approval (`R071-10`) remain separate mandatory gates.
- Makes no production-readiness or `stable` binary-compatibility claims for either module in `0.7.1`.
