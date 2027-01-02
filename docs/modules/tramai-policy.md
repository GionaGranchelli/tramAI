# Module: `tramai-policy`

> **One-liner:** Standalone canonical policy model, Kotlin DSL, semantic validator, deterministic evaluator, and canonical JSON codec.
> **Classification / maturity / publishability / release:** see [`config/quality/module-catalog.yml`](../../config/quality/module-catalog.yml) and the [module matrix](../../docs/reference/module-matrix.md)

## Status Notice

- **Publication & BOM status:** `public` / `published` / `included` in [`config/quality/module-catalog.yml`](../../config/quality/module-catalog.yml) and enrolled in `tramai-bom` with `maturity: preview` and `apiStability: preview` (authorized by accepted [`ADR-023`](../adr/adr-023-policy-as-code-071-preview-publication.md) in `R071-07`, amending [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)).
- **Compatibility boundary:** `preview` signatures are not release-frozen and make no production-readiness or `stable` binary-compatibility claims. Remote release distribution remains gated by `R071-08`–`R071-10`.

## Architecture

### Responsibility

Owns the standalone, framework-free Policy-as-Code foundation across PAC-1 through PAC-3:

- **Canonical policy model & identity (`dev.tramai.policy.model`, `dev.tramai.policy.identity`):** immutable `PolicyDefinition`, `PolicyRule`, `PolicyConstraint`, `PolicyScopeRef`, `ArtifactDigest`, and typed identifiers.
- **Kotlin DSL (`dev.tramai.policy.dsl`):** declarative `policy(...)` builder with zero retained executable lambdas (`PolicyIdentityRef`, `factRef`, `literal`, `eq`, `allOf`, etc.).
- **Schema & fact definitions (`dev.tramai.policy.schema`, `dev.tramai.policy.facts`):** `PolicySchema`, `PolicySchemaFactory`, `PolicyType`, `PolicyEnumValue`, `FactObservation`, and `TrustedFactSnapshot`.
- **Structural & semantic validation (`dev.tramai.policy.validation`):** `TrustedSchemaPolicyValidator` producing `PolicyValidationResult` and `ValidatedPolicy` (bound to schema identity and SHA-256 `ArtifactDigest`).
- **Deterministic evaluation (`dev.tramai.policy.evaluation`):** `TrustedPolicyEvaluator` evaluating `ValidatedPolicy` against `TrustedFactSnapshot` under bounded expression/resource budgets (`PolicyEvaluationResult`).
- **Canonical JSON & SHA-256 digests (`dev.tramai.policy.serialization`):** `PolicyJsonCodec` (`encode(PolicyDefinition): ByteArray`, `decode(ByteArray): PolicyDefinition`, `canonicalBytes(PolicyDefinition): ByteArray`) and `PolicyCodecException` for deterministic canonical JSON serialization and digest verification.

### Public entry points

- **Application developer API (`preview`):** `dev.tramai.policy.model.*`, `dev.tramai.policy.identity.*`, `dev.tramai.policy.expression.*`, `dev.tramai.policy.dsl.*`, `dev.tramai.policy.serialization.PolicyJsonCodec`, `dev.tramai.policy.serialization.PolicyCodecException`, and `dev.tramai.policy.evaluation.PolicyEvaluationResult` / `ResolvedPolicyConstraint`.
- **Host / runtime integration API (`preview`):** `dev.tramai.policy.schema.*`, `dev.tramai.policy.schema.factory.PolicySchemaFactory`, `dev.tramai.policy.facts.TrustedFactSnapshot` (`fromAuthenticatedHost(...)`), `dev.tramai.policy.validation.TrustedSchemaPolicyValidator`, `TrustedSchemaResolver`, `TrustedCapabilityView`, `ValidatedPolicy`, and `dev.tramai.policy.evaluation.TrustedPolicyEvaluator`.
- All public declarations are tracked in `tramai-policy/api/tramai-policy.api` (`105` public/protected types). Signatures are `preview` and not release-frozen.
- **Java interoperability:** `PolicySchemaFactory.create(...)` and `TrustedFactSnapshot.fromAuthenticatedHost(...)` are `@JvmStatic` and can be called directly on those classes from Java. Object `.INSTANCE` singletons without `@JvmStatic` (and, in `tramai-policy-runtime`, `ProviderInputRuntimeSchema.INSTANCE`, `ProviderInputRuntimeMapping.INSTANCE`, and `ProviderInputPolicyInstallationKt.installProviderInputPolicy(...)`) are accessed via standard Kotlin JVM entry points.

### Internal extension points

- Internal canonicalization (`PolicyCanonicalization`), resource-accounting (`PolicyResourceAccounting`, `ExpressionBudgetKt`, `SchemaBudgetKt`), defensive collection (`ImmutableCollectionsKt`, `StrictUtf8Kt`), and decoding helpers (`PolicyDecoder`, `StrictJsonReader`).
- `dev.tramai.policy.internal.*` packages and Kotlin `internal` types/file facades are hidden from Kotlin source consumers, though emitted as `public` in JVM bytecode per Kotlin compilation rules.
- `@JvmSynthetic` compiler bridges (`ValidatedPolicy.Companion.fromValidation$tramai_policy`), synthetic `DefaultConstructorMarker` overloads, and Kotlin `internal` mangled JVM methods (`rules$tramai_policy`, `constraints$tramai_policy`, `obligations$tramai_policy`, `arguments$tramai_policy`).

### Relationship with `tramai-policy-runtime`

`tramai-policy` owns pure policy definition, validation, evaluation, and canonical serialization with zero TramAI dependencies. [`tramai-policy-runtime`](./tramai-policy-runtime.md) depends on `tramai-policy` via `api` and adapts validated policies onto `tramai-security`'s `ProviderMinimizationPolicy` SPI using `ProviderInputRuntimeSchema` and `ProviderInputRuntimeMapping`.

### Significant dependencies

- **Enforced project isolation:** `:tramai-policy:verifyTramaiPolicyDependencyIsolation` checks `ProjectComponentIdentifier` on `compileClasspath` and `runtimeClasspath` in both `check` and `test` to enforce the absence of other TramAI project dependencies (this task does not enforce a general third-party dependency prohibition).
- **Observed external runtime dependencies:** `runtimeClasspath` contains only `org.jetbrains.kotlin:kotlin-stdlib:2.3.0`.

### Lifecycle ownership

- Owns no process, provider, persistence, filesystem, network, or clock resources.

### Thread-safety and concurrency

- Policy definitions, schemas, validated policies, and fact snapshots are immutable data; evaluation and serialization own no shared mutable state.

### Failure semantics

- Construction, decoding, validation, and resource-budget violations fail explicitly and deterministically (`PolicyValidationResult`, `PolicyEvaluationResult.Failed` / `Indeterminate`, `IllegalArgumentException`).
- `TrustedFactSnapshot` constructed via its 4-argument public constructor marks all facts unauthenticated (`isSourceAuthenticated == false`); only `TrustedFactSnapshot.fromAuthenticatedHost(...)` authenticates fact sources.
- `PolicyJsonCodec.encode(PolicyDefinition)` / `canonicalBytes(PolicyDefinition)` produce canonical UTF-8 artifact bytes; `PolicyJsonCodec.decode(ByteArray)` verifies canonical round-trip formatting and `contentDigest` integrity, throwing `PolicyCodecException` on malformed/tampered input, and returns an **unvalidated** `PolicyDefinition` that must still be passed to `TrustedSchemaPolicyValidator` before evaluation.

### Contract tests / TCKs

- `:tramai-policy:test` (`216` tests across `21` suites covering model immutability, DSL, schema/fact validation, canonicalization, JSON codec, expression/resource budgets, and evaluator determinism).
- `:tramai-policy:verifyTramaiPolicyDependencyIsolation` proves zero other TramAI project dependencies enter production `compileClasspath` or `runtimeClasspath`.

### Do not

- Do not depend on `dev.tramai.policy.internal.*`, `@JvmSynthetic` bridges, or `*$tramai_policy` mangled JVM members from external code.
- Do not add dependencies on TramAI runtime, security, provider, persistence, control-plane, or Spring modules.
- Do not add runtime provider enforcement, minimization projection, approval workflows, or evidence emission here — those belong to [`tramai-policy-runtime`](./tramai-policy-runtime.md), `tramai-security`, and `tramai-engine`.

### Historical PAC-1 boundary

Historical PAC-1 design records in [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md), [PAC-1 implementation boundary](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md), and [PAC-1 canonical model contract](../design/POLICY-AS-CODE-PAC-1-MODEL-CONTRACT.md) are preserved for auditability. Subsequent PAC-2 and PAC-3 milestones delivered the DSL, validation, evaluation, and canonical JSON capabilities documented above.

### Related architecture

- [ADR-022: Policy-as-Code Constraint Library](../adr/adr-022-policy-as-code-constraint-library.md)
- [ADR-023 (Accepted): Preview/Experimental Publication Scope for Policy-as-Code in 0.7.1](../adr/adr-023-policy-as-code-071-preview-publication.md)
- [PAC-1 implementation boundary](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md)
- [PAC-1 canonical model contract](../design/POLICY-AS-CODE-PAC-1-MODEL-CONTRACT.md)
- [ARCHITECTURE.md](../../ARCHITECTURE.md)
