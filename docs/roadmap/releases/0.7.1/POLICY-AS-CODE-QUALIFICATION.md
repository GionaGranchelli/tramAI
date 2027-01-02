# TramAI 0.7.1 — Policy as Code External Developer Qualification (`R071-06` / `R071-06A`)

> **Status:** Technical qualification complete (`R071-06A` reconciled)
> **Qualified Implementation SHA:** `54b5111382b31611bfe13070a3f4d2f71f1d98b3` (`master`, post-PR #702)
> **Environment:** Linux, Temurin/OpenJDK 21 (`JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`), clean `env -i` UTF-8
> **Scope:** Technical qualification of `:tramai-policy` (PAC-3) and `:tramai-policy-runtime` (PAC-4) for potential external developer consumption in TramAI `0.7.1`
> **Authority:** Read-only technical qualification. Does **not** authorize publication (`R071-07`) or release (`R071-10`).

---

## 1. Executive Recommendation

With `F-01` (`docs/modules/tramai-policy.md`) resolved directly in this PR, **zero unresolved qualification-blocking P0/P1 technical findings remain**. `F-02` (`ADR-023` acceptance) is an explicit owner approval gate in `R071-07`, not an unresolved technical defect.

| Target | Recommended Maturity | Technical Verdict | `R071-07` Gate Prerequisites |
| :--- | :--- | :---: | :--- |
| `:tramai-policy` | `preview` (`apiStability: preview`) | **GO** | Explicit owner PAC publication approval; accept `ADR-023` |
| `:tramai-policy-runtime` | `experimental` (`apiStability: experimental`) | **GO** | Explicit owner PAC publication approval; accept `ADR-023`; disclose `D04` coarse refusal & host-managed tenant scope |
| **Combined `R071-06`** | `preview` + `experimental` (**Option A**) | **GO** | Complete `R071-07` enrollment + `R071-08` published-artifact consumer proof before `R071-09` |

Both modules remain `internal_only` in `config/quality/module-catalog.yml` until explicit owner PAC publication approval is granted in `R071-07`.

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
| Fixed host schema & mapping | `:tramai-policy-runtime` | `ProviderInputRuntimeSchema`, `ProviderInputRuntimeMapping`, `ProviderInputRuntimeMapping.ObligationCatalogueEntry` |
| Runtime binding & restrictive composition | `:tramai-policy-runtime` | `PolicyBackedProviderMinimizationPolicy`, `PolicyBindingException` |
| Supported host installation | `:tramai-policy-runtime` | `installProviderInputPolicy(...)` |
| Minimization, projection, transport & evidence | `:tramai-security` / `:tramai-engine` | `ProviderInputRelease`, `ProviderInputProjector`, `ProviderInputTransportGate` |

### 2.2 Documentation Drift Resolved (`F-01`)

`docs/modules/tramai-policy.md` previously described only the historical PAC-1 boundary. It has been updated in this PR to document PAC-3 capabilities, supported developer/integration APIs, unsupported internal/synthetic surfaces, relationship with `tramai-policy-runtime`, current `internal_only` status, and proposed `preview` maturity while preserving historical PAC-1 and `ADR-022` records.

---

## 3. Public API & JVM Bytecode Exposure Audit

### 3.1 Reconciled Class-Level Inventory

Reconciled against `tramai-policy/build/libs/tramai-policy-0.7.1-SNAPSHOT.jar`, `tramai-policy-runtime/build/libs/tramai-policy-runtime-0.7.1-SNAPSHOT.jar`, `javap -public`, JVM class `access_flags`, and committed BCV `.api` dumps:

| Inventory Layer | `:tramai-policy` | `:tramai-policy-runtime` |
| :--- | :---: | :---: |
| Total `.class` files in JAR (excl. `META-INF/`) | `178` | `11` |
| JVM non-public (`JAR - PUB_JVM`, private / package-private) | `8` | `1` |
| JVM `public`/`protected` (`PUB_JVM`, `javap -public`) | `170` | `10` |
| BCV `.api` public/protected types (`BCV_API`) | `105` | `6` |
| `PUB_JVM - BCV_API` (JVM-public, excluded by BCV) | `65` | `4` |
| Exact reconciliation (`BCV_API + (PUB_JVM - BCV_API) + (JAR - PUB_JVM)`) | `105 + 65 + 8 = 178` | `6 + 4 + 1 = 11` |

#### Set-Difference Breakdown

- **`:tramai-policy` (`8` non-public + `65` JVM-public/BCV-excluded = `73` non-API classes):**
  - *JVM non-public (`8`):* `TrustedPolicyEvaluator$Companion`, `JsonStringScanner$Companion`, `TrustedSchemaPolicyValidator$Companion` (private companions); `SnapshotNumericAccounting`, `ExpansionAccounting`, `LimitedByteArrayOutputStream`, `Visit` (private classes); `CanonicalScalarEncodingKt$sortedStrings$sorted$1` (anonymous local comparator).
  - *Incidental compiler-generated `ACC_SYNTHETIC` (`4`):* `PolicyConditionEvaluator$WhenMappings`, `PolicyConstraintResolver$WhenMappings`, `PolicyScalarOrderingKt$WhenMappings`, `PolicyValidationDiagnostic$WhenMappings`.
  - *Incidental compiler-generated `$$inlined$` comparators (`2`):* `ResolvedConstraintOrdering$sort$$inlined$compareBy$1`, `CanonicalScalarEncodingKt$sortCanonicalValues$$inlined$sortedBy$1`.
  - *Kotlin `internal` file facades `*Kt` (`18`):* `PolicyScalarOrderingKt`, `TrustedFactSnapshotKt`, `PolicyIdentitiesKt`, `ExpressionBudgetKt`, `SchemaBudgetKt`, `CanonicalDocumentEncodingKt`, `CanonicalExpressionEncodingKt`, `CanonicalJsonKt`, `CanonicalOrderKeyKt`, `CanonicalScalarEncodingKt`, `ImmutableCollectionsKt`, `StrictUtf8Kt`, `PolicyResourceAccountingKt`, `ResourceIdentifiersKt`, `PolicySchemaKt`, `PolicySchemaFactoryKt`, `JsonDecodingKt`, `StrictJsonKt`.
  - *Kotlin `internal` types, nested sealed variants & companions (`41`):* `EvaluationContext`, `FactValueAcceptance`, `ObservationResolution` (`+ Absent/Present/Unresolved`), `PolicyConditionEvaluator`, `PolicyConstraintResolver`, `PolicyFactResolver`, `PolicyScalarOrdering`, `ResolvedConstraintOrdering`, `CanonicalJsonValue` (`+ Array/BooleanValue/Integer/Object/Text`), `CanonicalOrderKey`, `PolicyCanonicalization`, `PolicyScalarSemantics`, `PolicyResourceAccounting`, `PolicyResourceLimitCode`, `PolicyResourceLimitException`, `PolicyResourceLimits`, `BoundedDecodeBudget` (`+ Companion`), `JsonNumberScanner`, `JsonStringScanner`, `PolicyDecoder`, `PolicyScalarDecoder`, `StrictJsonReader` (`+ Value + 6 subtypes`), `PolicyExpressionValidation` (`+ Companion`), `ValidationState`.
- **`:tramai-policy-runtime` (`1` non-public + `4` JVM-public/BCV-excluded = `5` non-API classes):**
  - *JVM non-public (`1`):* `PolicyBackedProviderMinimizationPolicy$MappedConstraints` (private data class).
  - *Incidental compiler-generated `ACC_SYNTHETIC` (`1`):* `ProviderInputRuntimeMapping$WhenMappings`.
  - *Kotlin `internal` file facade (`1`):* `ProviderInputCapabilityViewFactoryKt`.
  - *Kotlin `internal` types (`2`):* `ProviderInputCapabilityViewFactory`, `ProviderInputRuntimeFactSnapshotFactory`.
  - *BCV `.api` (`6` types):* `PolicyBackedProviderMinimizationPolicy`, `PolicyBindingException`, `ProviderInputPolicyInstallationKt`, `ProviderInputRuntimeMapping`, `ProviderInputRuntimeMapping$ObligationCatalogueEntry`, `ProviderInputRuntimeSchema`.

### 3.2 API Classification & Trusted-Invariant Surfaces

1. **Supported application developer API (`:tramai-policy`):** `dev.tramai.policy.model.*`, `dev.tramai.policy.identity.*`, `dev.tramai.policy.expression.*`, `dev.tramai.policy.dsl.*`, `PolicyJsonCodec`, `PolicyCodecException`, `PolicyEvaluationResult`, and `ResolvedPolicyConstraint` variants.
2. **Supported integration & extension API (`:tramai-policy`):** `PolicySchema`, `dev.tramai.policy.schema.factory.PolicySchemaFactory`, `TrustedFactSnapshot` (`fromAuthenticatedHost`), `FactObservation`, `PolicyFactValue`, `TrustedSchemaPolicyValidator`, `ValidatedPolicy`, `TrustedSchemaResolver`, `TrustedCapabilityView`, and `TrustedPolicyEvaluator`.
3. **Experimental runtime integration (`:tramai-policy-runtime`, all `6` `.api` types):** `PolicyBackedProviderMinimizationPolicy`, `PolicyBindingException`, `ProviderInputPolicyInstallationKt.installProviderInputPolicy`, `ProviderInputRuntimeSchema`, `ProviderInputRuntimeMapping`, `ProviderInputRuntimeMapping.ObligationCatalogueEntry`.
4. **Incidental compiler-generated exposure:** `$WhenMappings` (`4` + `1`), `$$inlined$` comparators (`2`), `DefaultConstructorMarker` constructor on `ValidatedPolicy`, `copy$default` on data classes (`ArtifactDigest`, `ObligationCatalogueEntry`, etc.), and `5` mangled `*$tramai_policy` methods on `.api` classes (`MinimizationBuilder.obligations$tramai_policy`, `ObligationBuilder.arguments$tramai_policy`, `PolicyDefinitionBuilder.rules$tramai_policy`, `PolicyRuleBuilder.constraints$tramai_policy`, `ValidatedPolicy.Companion.fromValidation$tramai_policy`).
5. **Unsupported implementation details:** All `18 + 41 = 59` (`:tramai-policy`) and `1 + 2 = 3` (`:tramai-policy-runtime`) Kotlin `internal` classes/facades.
6. **Accidental exposure requiring remediation:** **None** that breaks trusted invariants:
   - `ValidatedPolicy`: 3-arg constructor is `private`; 4-arg `DefaultConstructorMarker` constructor is `ACC_SYNTHETIC`; `fromValidation$tramai_policy` is `@JvmSynthetic` (`PolicyValidationContract.kt:46`).
   - `TrustedFactSnapshot`: 4-arg public constructor leaves `authenticatedFactIds = emptySet()` (`isSourceAuthenticated(factId)` returns `false`); only `fromAuthenticatedHost(...)` authenticates fact sources.
   - `PolicyBackedProviderMinimizationPolicy`: direct constructor is public (for host integration); unsupported misuse with a mismatched minimizer map is explicitly outside the `installProviderInputPolicy` guarantee.
   - `ProviderRoutingConfiguration.copy(...)`: does **not** preserve `minimizationPolicy` or `minimizers` installed via `withMinimization`.

### 3.3 Isolated Kotlin & Java Compilation Boundary Probes

Executed without `-Xfriend-paths` or project substitution using `javac` (JDK 21) and `org.jetbrains.kotlin.cli.jvm.K2JVMCompiler` (`2.3.0`) directly against the built JARs (`tramai-policy-0.7.1-SNAPSHOT.jar`, `tramai-policy-runtime-0.7.1-SNAPSHOT.jar`, `tramai-security-0.7.1-SNAPSHOT.jar`, `tramai-core-0.7.1-SNAPSHOT.jar`):

| Probe Target | Kotlin (`K2JVMCompiler 2.3.0`) | Java (`javac`) | Invariant Impact |
| :--- | :--- | :--- | :--- |
| Positive control (`ProviderInputRuntimeMapping` + `ObligationCatalogueEntry`) | **PASS** (`exit=0`) | **PASS** (`exit=0`) | Supported `.api` contract |
| `ValidatedPolicy(def, schema, digest)` (3-arg) | **REJECTED** (`exit=1`: `it is private in 'ValidatedPolicy'`) | **REJECTED** (`exit=1`: `has private access in ValidatedPolicy`) | Trusted validation intact |
| `ValidatedPolicy(..., null)` (4-arg `DefaultConstructorMarker`) | N/A | **REJECTED** (`exit=1`: `cannot be applied to given types`) | Trusted validation intact |
| `ValidatedPolicy.Companion.fromValidation` / `fromValidation$tramai_policy` | **REJECTED** (`exit=1`: `it is internal in 'ValidatedPolicy.Companion'`) | **REJECTED** (`exit=1`: `cannot find symbol`) | `@JvmSynthetic` blocks Java |
| `PolicyCanonicalization` (`internal object`) | **REJECTED** (`exit=1`: `it is internal in file`) | **COMPILES** (`exit=0`) | Unsupported internal utility |
| `PolicyResourceLimitCode` (`internal enum`) | **REJECTED** (`exit=1`: `it is internal in file`) | **COMPILES** (`exit=0`) | Unsupported internal enum |
| `ImmutableCollectionsKt` (`internal` facade) | **REJECTED** (`exit=1`: `unresolved reference`) | **COMPILES** (`exit=0`) | Unsupported internal helper |
| `PolicyDefinitionBuilder.rules$tramai_policy()` | **REJECTED** (`exit=1`: `unresolved reference`) | **COMPILES** (`exit=0`) | Unvalidated DSL builder only |
| `ProviderInputCapabilityViewFactory` (`internal object`) | **REJECTED** (`exit=1`: `it is internal in file`) | **COMPILES** (`exit=0`) | Read-only helper; no bypass |

**Note on `ValidatedPolicyConstructionBoundaryTest.java`:** That existing test uses JVM reflection (`getDeclaredConstructors()`, `getDeclaredMethods()`) rather than source compilation, and uses `allMatch` after `filter(...)` (which would pass vacuously if the filter matched zero members, though currently 1 synthetic constructor and 1 synthetic `fromValidation$tramai_policy` method are present). The isolated `javac` and `K2JVMCompiler` probes above provide the actual source-compilation proof.

---

## 4. Dependency Isolation & Compatibility Evidence

- `./gradlew --no-daemon :tramai-policy:verifyTramaiPolicyDependencyIsolation` — **PASSED** (enforces via `ProjectComponentIdentifier` that zero other TramAI project dependencies enter `compileClasspath` or `runtimeClasspath`; this task does not enforce a general third-party dependency prohibition) (**VERIFIED**).
- `:tramai-policy` `runtimeClasspath` is observed to contain **only** `org.jetbrains.kotlin:kotlin-stdlib:2.3.0` (**VERIFIED**).
- `:tramai-core`, `:tramai-security`, and `:tramai-engine` `runtimeClasspath` contain **zero** references to `tramai-policy` or `tramai-policy-runtime` (**VERIFIED**).
- `./gradlew --no-daemon verify060Architecture` — **PASSED** (`229` tasks in `1m 19s`) (**VERIFIED**).
- Neither module is enrolled in `tramai-bom` (`46` entries) or `verifySovereignRuntimeSignedBundle` (`22` modules) (**VERIFIED**).

---

## 5. Determinism, Canonicalization & Fail-Closed Semantics

- `:tramai-policy:test` (`--rerun-tasks`): `216` tests, `0` failures, `0` errors, `0` skipped (`21` suites) (**VERIFIED**).
- `:tramai-policy-runtime:test` (`--rerun-tasks`): `51` tests, `0` failures, `0` errors, `0` skipped (`5` suites) (**VERIFIED**).
- No executable lambdas retained; `PolicyJsonCodec` round-trips canonical JSON and verifies `contentDigest`; `ExpressionBudget`, `SchemaBudget`, and `StrictUtf8` enforce resource bounds.

---

## 6. Runtime Enforcement Traceability Matrix

Reconciled against fresh (`--rerun-tasks`) execution on `54b5111382b31611bfe13070a3f4d2f71f1d98b3`:
- `PolicyRuntimeEnforcementTest`: `22` tests, `0` failures, `0` errors, `0` skipped (**VERIFIED**).
- `PolicyStreamingRuntimeEnforcementTest`: `4` tests, `0` failures, `0` errors, `0` skipped (**VERIFIED**).

| Requirement / Invariant | Test Class & Exact Method Name(s) | Result |
| :--- | :--- | :---: |
| **Zero-transport denial (sync & streaming)** | `PolicyRuntimeEnforcementTest`: `D01 synchronous invocation denied by PAC produces zero provider transport calls`, `D07 fallback deployment denied by PAC receives zero calls`; `PolicyStreamingRuntimeEnforcementTest`: `D02 streaming invocation denied by PAC produces zero provider transport calls including lazy collection` | **PASS** |
| **Synchronous projection & minimization (`D03`)** | `PolicyRuntimeEnforcementTest`: `D03 synchronous invocation with existing and PAC obligations sends only projected request`, `D12 engine configuration carries adapter and minimizers through existing path` | **PASS** |
| **Streaming projection & minimization (`D04` test)** | `PolicyStreamingRuntimeEnforcementTest`: `D04 streaming invocation with PAC obligation sends only projected request` *(distinct from PAC-4 architecture decision `D04`)* | **PASS** |
| **Retry & fallback isolation** | `PolicyRuntimeEnforcementTest`: `D05 retry reevaluates the release boundary on every attempt`, `D06 fallback reevaluates its own deployment independently`, `D08 independently permitted fallback receives its own projected request`, `D09 projected request is not reused across deployments` | **PASS** |
| **Restrictive composition (`A01`–`A10`)** | `PolicyAdapterCompositionTest`: `A01 base RawPermitted plus empty PAC constraints remains RawPermitted`, `A02 base Required REDACT_PII plus empty PAC constraints preserves obligation`, `A03 base MissingOrDenied remains denied without evaluating PAC`, `A04 PAC denial dominates base RawPermitted`, `A05 PAC denial dominates base Required obligations`, `A06 RawPermitted plus PAC redact-pii produces Required`, `A07 existing REDACT_PII plus PAC redact-secrets produces union`, `A08 duplicate obligations accumulate without loss`, `A09 multiple PAC minimization constraints accumulate`, `A10 denial dominates when minimization constraints also match` | **PASS** |
| **Indeterminate / failed evaluation fails closed (`A11`–`A12`)** | `PolicyAdapterCompositionTest`: `A11 indeterminate evaluation fails closed through composition`, `A12 failed evaluation fails closed` | **PASS** |
| **Missing minimizers / invalid binding** | `PolicyAdapterCompositionTest`: `A15 missing minimizer handler prevents binding`; `ProviderInputPolicyInstallationTest`: `R05-B missing required handler refuses installation before modification`; `PolicyRuntimeEnforcementTest`: `D10 invalid policy binding cannot silently enable a raw provider invocation` | **PASS** |
| **Deployment identity & routing mismatches** | `PolicyRuntimeEnforcementTest`: `C01 deployment identity mismatch refuses before invoking the adapter`, `C02 missing workload zone or classification refuses before the adapter`, `C03 incompatible trust zone pair refuses before the adapter`, `C04 classification zone prohibition refuses before the adapter`, `C05 permissive PAC result cannot override an existing release refusal`, `R01 out-of-bounds deployment identifier fails closed with denied evidence` | **PASS** |
| **Cancellation & interruption preservation** | `PolicyAdapterCompositionTest`: `R03-A base cancellation propagates unchanged`, `R03-B base interruption propagates with interrupt flag preserved`, `R03-C ordinary base failure fails closed`, `R03-D clock cancellation propagates unchanged`, `R03-E clock interruption propagates with interrupt flag preserved`, `R03-F ordinary clock failure fails closed` | **PASS** |
| **Evidence generation** | `PolicyRuntimeEnforcementTest`: `E01 PAC denial produces DENIED evidence with MISSING_RELEASE_POLICY reason`, `E02 successful minimization produces MINIMIZED evidence with correct redaction count`, `E03 raw release remains RAW_PERMITTED when PAC is neutral`, `E04 projection refusal produces the existing refusal evidence`; `PolicyStreamingRuntimeEnforcementTest`: `E05 streaming denial records evidence for the selected deployment and attempt` | **PASS** |
| **DSL / JSON equivalence** | `PolicyEndToEndExampleTest`: `dsl policy binds to one immutable revision and digest`, `json route round-trips and revalidates through the same construction path`; `PolicyRuntimeEnforcementTest`: `R04 DSL and JSON policy routes produce equivalent runtime enforcement` | **PASS** |
| **Supported installation (`R05-A`..`R05-E`)** | `ProviderInputPolicyInstallationTest`: `R05-A missing governed topology refuses installation`, `R05-B missing required handler refuses installation before modification`, `R05-C mutable registry is captured defensively`, `R05-D unknown capability refuses installation without partial modification`, `installation returns the configured routing instance`; `PolicyRuntimeEnforcementTest`: `R05-E supported installation drives engine enforcement with configured minimizers` | **PASS** |
| **Non-PAC preservation** | `PolicyRuntimeEnforcementTest`: `D11 existing non-PAC configuration retains prior behaviour`; `PolicyStreamingRuntimeEnforcementTest`: `D11 streaming non-PAC configuration retains prior behaviour` | **PASS** |

---

## 7. Governance & Evidence Limitations (Accepted for Experimental `0.7.1`)

- **PAC-4 Decision `D04` (distinct from streaming enforcement test `D04`):** `MinimizationRequirement.MissingOrDenied` maps to `ReleaseRefusal.MISSING_RELEASE_POLICY`. Runtime evidence cannot distinguish a PAC policy denial, an indeterminate evaluation, an evaluation failure, or a missing minimization policy, and emits no policy ID, digest, or rule-level attribution.
- **No per-tenant adapter isolation:** `ProviderMinimizationPolicy.resolve(DataClassification, ProviderDeployment)` receives no workload or tenant identity; hosts must install each adapter only on the routing configuration matching its `PolicyScopeRef`.
- **Configuration copy lifecycle:** `ProviderRoutingConfiguration.withMinimization` mutates in place, and `ProviderRoutingConfiguration.copy(...)` does **not** preserve `minimizationPolicy` or `minimizers`. Hosts must perform any `.copy(...)` calls before `installProviderInputPolicy(...)`.

---

## 8. External Consumer Rehearsal Scope & Reproducibility

### 8.1 What the Isolated Rehearsal Executed

An isolated standalone Gradle project (built outside the monorepo against `tramai-policy-0.7.1-SNAPSHOT.jar`, `tramai-policy-runtime-0.7.1-SNAPSHOT.jar`, `tramai-security-0.7.1-SNAPSHOT.jar`, and `tramai-core-0.7.1-SNAPSHOT.jar`, `BUILD SUCCESSFUL in 9s`) executed both Kotlin (`KotlinConsumerRehearsalTest`) and Java (`JavaConsumerRehearsalTest`) journeys covering:
1. Constructing policies via Kotlin DSL (`policy(...)`) and decoding canonical JSON (`PolicyJsonCodec`).
2. Validating against `ProviderInputRuntimeSchema` (`TrustedSchemaPolicyValidator`) and verifying `ArtifactDigest`.
3. Installing the adapter onto a governed `ProviderRoutingConfiguration` via `installProviderInputPolicy(...)`.
4. Calling `resolve(classification, deployment)` directly on the installed `PolicyBackedProviderMinimizationPolicy` to observe `RawPermitted`, `Required(setOf(REDACT_PII))`, and `MissingOrDenied`.

**What the rehearsal did NOT execute:** End-to-end `Tramai` proxy/engine provider transport, `ProviderInputProjector` payload redaction, or `RuntimeEvidenceBundle` emission. Resolving `Required(REDACT_PII)` from `resolve(...)` proves obligation selection only, **not** that provider transport received redacted data; outbound redaction and transport enforcement are proven by `PolicyRuntimeEnforcementTest` (`D03`, `E02`, `R05-E`) and `PolicyStreamingRuntimeEnforcementTest` (`D04`), and full published-artifact consumer execution belongs to `R071-08`.

### 8.2 Reproducible Standalone Fixture Setup

To reproduce without monorepo project substitution, build the four JARs (`./gradlew :tramai-policy:jar :tramai-policy-runtime:jar :tramai-security:jar :tramai-core:jar`) and point a standalone Gradle Kotlin/JVM project's `implementation(files(...))` at those four `build/libs/*-0.7.1-SNAPSHOT.jar` files (plus `kotlinx-coroutines-core` and JUnit 5).

---

## 9. Findings & Disposition

| ID | Severity | Finding | Disposition in `R071-06A` |
| :--- | :---: | :--- | :--- |
| **F-01** | **P1** | `docs/modules/tramai-policy.md` described only PAC-1 and forbade DSL/validator/evaluator/codec | **RESOLVED** in PR #703 (`docs/modules/tramai-policy.md` updated for PAC-3 & `preview`) |
| **F-02** | **P1 (Gate)** | `ADR-022` marks both modules `internal_only` | **OPEN GATE** for `R071-07`: accept proposed `ADR-023` with explicit owner PAC approval |
| **F-03** | **P2** | Policy modules not enrolled in `config/quality/test-quality.yml` mutation families | **DEFERRED** to `R071-07` enrollment decision / `0.7.2` |
| **F-04** | **P2** | Coarse refusal attribution (`MISSING_RELEASE_POLICY`) and host-managed tenant scope | **ACCEPTED** for experimental `0.7.1`; disclosed in `ADR-023` & module docs |
| **F-05** | **P3** | Java ergonomics (`ProviderInputPolicyInstallationKt`, `INSTANCE`, JSON `contentDigest` requirement) | **DOCUMENTED** in `tramai-policy.md`; convenience wrappers deferred to `0.7.2` |
