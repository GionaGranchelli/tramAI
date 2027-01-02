# TramAI 0.7.1 — Policy as Code External Developer Qualification (`R071-06`)

> **Status:** Technical qualification complete (`R071-06`)
> **Qualified SHA:** `54b5111382b31611bfe13070a3f4d2f71f1d98b3` (`master`, post-PR #702)
> **Environment:** Linux, Temurin/OpenJDK 21 (`JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`), clean `env -i` UTF-8
> **Scope:** Technical qualification of `:tramai-policy` (PAC-3) and `:tramai-policy-runtime` (PAC-4) for potential external developer consumption in TramAI `0.7.1`
> **Authority:** Read-only qualification. Does **not** authorize publication (`R071-07`) or release (`R071-10`).

---

## 1. Executive Recommendation

**Combined `R071-06` Technical Verdict: `GO` (Option A — Include both modules: `:tramai-policy` as `preview` and `:tramai-policy-runtime` as `experimental`)**

| Target | Recommended Maturity | Verdict | Conditions Before Enrollment (`R071-07`) |
| :--- | :--- | :--- | :--- |
| `:tramai-policy` | `preview` (`apiStability: preview`) | **GO** | Update stale PAC-1 module card (`docs/modules/tramai-policy.md`); owner PAC approval; `ADR-023` acceptance |
| `:tramai-policy-runtime` | `experimental` (`apiStability: experimental`) | **GO** | Disclose PAC-4 limitations (`D04` coarse refusal, no per-tenant isolation in SPI); owner PAC approval; `ADR-023` acceptance |
| **Combined `R071-06`** | `preview` + `experimental` | **GO** | Complete `R071-07` enrollment + `R071-08` published-artifact consumer proof before `R071-09` |

A positive technical recommendation does **not** authorize publication. Both modules remain `internal_only` in `config/quality/module-catalog.yml` until explicit owner PAC publication approval is granted in `R071-07`.

---

## 2. Implementation & Architecture Inventory

### 2.1 Module Ownership & Dependency Graph

```text
tramai-policy (kotlin-stdlib only; 0 TramAI deps)
   ^
   | api
tramai-policy-runtime (thin adapter) ---> tramai-security ---> tramai-core
   ^
   | testImplementation only
tramai-engine (production code has 0 deps on policy modules)
```

| Capability | Owning Module | Key Symbols |
| :--- | :--- | :--- |
| Policy model, identity & immutability | `:tramai-policy` | `PolicyDefinition`, `PolicyRule`, `PolicyScopeRef`, `ArtifactDigest` |
| Kotlin DSL (zero retained lambdas) | `:tramai-policy` | `policy(...)`, `PolicyIdentityRef`, `factRef`, `literal`, `eq`, `allOf` |
| Schema & fact definitions | `:tramai-policy` | `PolicySchema`, `PolicySchemaFactory`, `TrustedFactSnapshot` |
| Structural & semantic validation | `:tramai-policy` | `TrustedSchemaPolicyValidator`, `ValidatedPolicy`, `PolicyValidationResult` |
| Deterministic evaluation | `:tramai-policy` | `TrustedPolicyEvaluator`, `PolicyEvaluationResult`, `ExpressionBudget` |
| Canonical JSON & SHA-256 digests | `:tramai-policy` | `PolicyJsonCodec`, `PolicyCanonicalization` (internal) |
| Fixed host schema & mapping | `:tramai-policy-runtime` | `ProviderInputRuntimeSchema`, `ProviderInputRuntimeMapping` |
| Runtime binding & restrictive composition | `:tramai-policy-runtime` | `PolicyBackedProviderMinimizationPolicy`, `PolicyBindingException` |
| Supported host installation | `:tramai-policy-runtime` | `installProviderInputPolicy(...)` |
| Minimization, projection, transport & evidence | `:tramai-security` / `:tramai-engine` | `ProviderInputRelease`, `ProviderInputProjector`, `ProviderInputTransportGate` |

### 2.2 Documentation Drift Reconciled

- `docs/modules/tramai-policy.md` still describes the historical **PAC-1** boundary (`"PAC-1 contains model data only; policy authoring, validation, evaluation, serialization and runtime integration are later milestones"` and `"Do not add a DSL, evaluator, semantic validator, codec..."`). In reality, `:tramai-policy` already delivers PAC-2/PAC-3 DSL, validation, evaluation, canonicalization, and JSON codec. Updating this module card is a **P1 prerequisite** before `R071-07` publication enrollment.

---

## 3. Public API & JVM Bytecode Exposure Audit

### 3.1 Inventory Summary

| Module | JAR `.class` files | Public JVM classes (`javap -public`) | BCV `.api` public types | `dev.tramai.policy.internal.*` in `.api` | Inline / `reified` functions |
| :--- | :---: | :---: | :---: | :---: | :---: |
| `:tramai-policy` | `178` | `170` | `105` | `0` | `0` |
| `:tramai-policy-runtime` | `11` | `10` | `5` | N/A | `0` |

### 3.2 Exposure Classification

- **Category A (Intentional supported developer API — `:tramai-policy`):** `PolicyDefinition`, `PolicyRule`, `PolicyScopeRef`, `PolicySchema`, `PolicySchemaFactory`, `TrustedSchemaPolicyValidator`, `ValidatedPolicy`, `TrustedPolicyEvaluator`, `TrustedFactSnapshot`, `PolicyJsonCodec`, and `dev.tramai.policy.dsl.*`.
- **Category B (Intentional experimental integration API — `:tramai-policy-runtime`):** `PolicyBackedProviderMinimizationPolicy`, `PolicyBindingException`, `ProviderInputPolicyInstallationKt.installProviderInputPolicy`, `ProviderInputRuntimeSchema`, `ProviderInputRuntimeMapping`.
- **Category C (Compiler-generated / `@JvmSynthetic` bridges with justified risk):**
  - `ValidatedPolicy.Companion.fromValidation$tramai_policy` is annotated `@JvmSynthetic` (`PolicyValidationContract.kt:46`), making it `ACC_SYNTHETIC` in bytecode so neither Kotlin nor Java source can invoke it (`ValidatedPolicyConstructionBoundaryTest` verifies `Method::isSynthetic`).
  - `obligations$tramai_policy()`, `arguments$tramai_policy()`, `rules$tramai_policy()`, `constraints$tramai_policy()`, `readNumber$tramai_policy()`, `diagnostic$tramai_policy(...)`, and `DefaultConstructorMarker` bridges are standard Kotlin `internal` / default-arg bytecode.
- **Category E (Internal implementation hidden from Kotlin & `.api`, `public` in JVM bytecode):** `dev.tramai.policy.internal.*` classes (`CanonicalJsonKt`, `PolicyCanonicalization`, `PolicyResourceAccounting`, `ExpressionBudgetKt`, `SchemaBudgetKt`, `StrictUtf8Kt`) are Kotlin `internal` (excluded from `tramai-policy.api`), though JVM bytecode visibility is `public` because Kotlin compiles `internal` classes to `public` JVM classes.
- **Category D (Accidental exposure requiring remediation):** **None** identified that breaks trusted binding or validation invariants.

---

## 4. Dependency Isolation & Compatibility Evidence

- `./gradlew --no-daemon :tramai-policy:verifyTramaiPolicyDependencyIsolation` — **PASSED** (**VERIFIED**).
- `:tramai-policy` `runtimeClasspath` contains **only** `org.jetbrains.kotlin:kotlin-stdlib:2.3.0` (zero TramAI runtime or third-party dependencies) (**VERIFIED**).
- `:tramai-policy-runtime` `compileClasspath` depends only on `:tramai-policy` and `:tramai-security` (`:tramai-core`) (**VERIFIED**).
- `:tramai-core`, `:tramai-security`, and `:tramai-engine` `runtimeClasspath` contain **zero** references to `tramai-policy` or `tramai-policy-runtime` (**VERIFIED**).
- `./gradlew --no-daemon verify060Architecture` — **PASSED** (`229` tasks executed in `1m 19s`) (**VERIFIED**).
- Neither policy module is enrolled in `tramai-bom` (`46` entries) or `verifySovereignRuntimeSignedBundle` (`22` modules) (**VERIFIED**).

---

## 5. Determinism, Canonicalization & Fail-Closed Semantics

- **Executed fresh module tests (`--rerun-tasks`):**
  - `:tramai-policy:test`: `216` tests, `0` failures, `0` errors, `0` skipped (`21` suites) (**VERIFIED**).
  - `:tramai-policy-runtime:test`: `51` tests, `0` failures, `0` errors, `0` skipped (`5` suites) (**VERIFIED**).
- **Determinism & canonicalization:** No executable lambdas retained; `PolicyJsonCodec` round-trips canonical JSON and preserves `ArtifactDigest`; `ExpressionBudget`, `SchemaBudget`, and `StrictUtf8` enforce resource bounds.
- **Fail-closed semantics:** `Indeterminate`, `Failed`, and unexpected ordinary exceptions map to `MinimizationRequirement.MissingOrDenied`; `InterruptedException` (preserving interrupt flag) and `CancellationException` propagate (`R03-A..F`).

---

## 6. Runtime Enforcement Traceability Matrix

Reconciled against fresh (`--rerun-tasks`) execution on `54b5111382b31611bfe13070a3f4d2f71f1d98b3`:
- `PolicyRuntimeEnforcementTest`: `22` tests, `0` failures, `0` errors, `0` skipped (**VERIFIED**).
- `PolicyStreamingRuntimeEnforcementTest`: `4` tests, `0` failures, `0` errors, `0` skipped (**VERIFIED**).

| Invariant | Production Authority | Test Evidence | Result | Residual Risk |
| :--- | :--- | :--- | :--- | :--- |
| Sync & streaming PAC denial -> 0 provider calls | `ProviderInputTransportGate` | `PolicyRuntimeEnforcementTest` (`22`), `PolicyStreamingRuntimeEnforcementTest` (`4`) | **PASS** | Low |
| Minimization before provider exposure | `ProviderInputProjector` | `PolicyRuntimeEnforcementTest` (`D04`, `R04`) | **PASS** | Low |
| Restrictive-only composition | `PolicyBackedProviderMinimizationPolicy.compose` | `PolicyAdapterCompositionTest` (`A01`–`A10`) | **PASS** | Low |
| Indeterminate / out-of-bounds fails closed | `TrustedPolicyEvaluator`, adapter `resolve` | `A11`, `R01`, `A12` | **PASS** | Low |
| Interruption / cancellation never swallowed | `PolicyBackedProviderMinimizationPolicy.resolve` | `R03-A`..`R03-F` | **PASS** | Low |
| Retry reevaluation & fallback isolation | `TramaiInvocationHandler`, `ProviderInputProjector` | `D05`, `D07`, `D09` | **PASS** | Low |
| Supported installation refuses incomplete topology | `installProviderInputPolicy` | `R05-A`..`R05-E` | **PASS** | Host must not mutate routing after install |
| Non-PAC behavior preserved | `ProviderRoutingConfiguration` | `D11` | **PASS** | None |

---

## 7. Governance & Evidence Limitations (Accepted for Experimental `0.7.1`)

- **PAC-4 Integration Decision `D04` (distinct from enforcement test `D04`):** `MinimizationRequirement.MissingOrDenied` maps to `ReleaseRefusal.MISSING_RELEASE_POLICY`. Runtime evidence cannot distinguish a PAC policy denial, an indeterminate evaluation, an evaluation failure, or a missing minimization policy, and emits no policy ID, digest, or rule-level attribution.
- **No per-tenant adapter isolation:** `ProviderMinimizationPolicy.resolve(DataClassification, ProviderDeployment)` receives no workload/tenant identity; hosts must install the adapter only on the configuration matching the policy's `PolicyScopeRef`.
- **Documentation constraints:** Documentation must **not** claim rule-level refusal attribution, dynamic policy reload, or multi-tenant policy selection for `0.7.1`.

---

## 8. External Developer Usability Rehearsal (Phase 7)

Executed an isolated standalone Gradle project (`/tmp/r071-06-usability-rehearsal`, outside the monorepo) compiling and running both Kotlin (`KotlinConsumerRehearsalTest`) and Java (`JavaConsumerRehearsalTest`) against the built JARs (`BUILD SUCCESSFUL in 9s`, **VERIFIED**).

- **Kotlin journey:** DSL policy definition -> `PolicyJsonCodec` round-trip -> `TrustedSchemaPolicyValidator` -> `installProviderInputPolicy` -> `RawPermitted` / `Required(REDACT_PII)` / `MissingOrDenied` + 71-char `sha256:...` digest all worked cleanly.
- **Java interop:** Works without internal access, with ergonomic friction (P3): `ProviderInputPolicyInstallationKt.installProviderInputPolicy(...)`, `ProviderInputRuntimeSchema.INSTANCE`, no `@JvmStatic` helpers, and `PolicyJsonCodec.decode` requires `"contentDigest"` in raw JSON envelopes.

---

## 9. Prioritized Findings & Remediation Plan

| ID | Severity | Finding | Affected Module / File | Minimum Remediation |
| :--- | :---: | :--- | :--- | :--- |
| **F-01** | **P1** | `docs/modules/tramai-policy.md` still describes PAC-1 model-only boundary and forbids DSL/validator/evaluator/codec | `docs/modules/tramai-policy.md` | Rewrite module card to reflect PAC-3 capabilities and `preview` API surface before `R071-07` |
| **F-02** | **P1** | `ADR-022` still marks both policy modules `internal-only` and excluded from publication/BOM | `docs/adr/adr-022-policy-as-code-constraint-library.md` | Accept proposed `ADR-023` alongside owner PAC approval in `R071-07` |
| **F-03** | **P2** | `:tramai-policy` and `:tramai-policy-runtime` are not yet enrolled in `config/quality/test-quality.yml` mutation families | `config/quality/test-quality.yml` | Decide during `R071-07` whether to enroll or defer to `0.7.2` |
| **F-04** | **P2** | Coarse refusal attribution (`MISSING_RELEASE_POLICY`) and host-managed tenant scope | `:tramai-policy-runtime` | Disclose explicitly in `0.7.1` release notes; address in `0.7.2` |
| **F-05** | **P3** | Java ergonomics (`ProviderInputPolicyInstallationKt`, `INSTANCE` without `@JvmStatic`, JSON `contentDigest` documentation) | `:tramai-policy`, `:tramai-policy-runtime` | Document JSON envelope in `tramai-policy.md`; defer `@JvmName`/`@JvmStatic` convenience wrappers to `0.7.2` |

---

## 10. `R071-07` Enrollment Prerequisites (Not Implemented Here)

1. Explicit owner PAC publication approval.
2. Acceptance of proposed [`ADR-023`](../../../adr/adr-023-policy-as-code-071-preview-publication.md) and update of `docs/modules/tramai-policy.md`.
3. Update `config/quality/module-catalog.yml` (`tramai-policy`: `published` / `preview`; `tramai-policy-runtime`: `published` / `experimental`), `tramai-bom`, and `docs/reference/module-matrix.md`.
4. Add exact hash-bound `ACTIVE` `0.7.1` entries to `config/quality/api-migrations.yml` for any subsequent `preview`/`experimental` API dump changes.
5. Verify `verifySovereignRuntimePublication`, `verifySovereignRuntimeSignedBundle`, and `R071-08` standalone published-artifact consumer example.
