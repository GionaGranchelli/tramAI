# Module: `tramai-policy-runtime`

> **One-liner:** Thin experimental adapter mapping validated provider-input policies onto the existing provider-input release path.
> **Classification / maturity / publishability / release:** see [`config/quality/module-catalog.yml`](../../config/quality/module-catalog.yml) and the [module matrix](../../docs/reference/module-matrix.md)

## Architecture

### Responsibility

Owns the PAC-4 experimental provider-input runtime integration: one fixed host schema, authoritative runtime fact mapping, immutable validated policy binding, the closed obligation-to-minimization catalogue, and the restrictive composition of policy results with the existing minimization requirement. It owns no policy expression, schema, validation, evaluation or canonicalization logic; those remain with `tramai-policy`.

### Public entry points

- `PolicyBackedProviderMinimizationPolicy`: the additive `ProviderMinimizationPolicy` wrapper and the only runtime surface.
- `ProviderInputRuntimeSchema`: the fixed host schema identifiers and the single immutable schema instance.
- `ProviderInputRuntimeMapping`: the closed obligation and enum mapping catalogue.
- `PolicyBindingException`: the safe construction-failure signal for an invalid explicit binding.
- `installProviderInputPolicy`: the supported explicit host installation path (see
  [Supported installation](#supported-installation)). It binds one immutable validated policy and
  its minimizer registry consistently through the existing
  `ProviderRoutingConfiguration.withMinimization` path and refuses incomplete explicit
  configuration before modifying anything.

### Internal extension points

- Internal fact-snapshot factory and capability-view factory; both are derived exclusively from the authoritative runtime arguments and the configured minimizer registry. There is no entry point accepting arbitrary caller or request observations.

### Significant dependencies

- `tramai-policy` (policy model, validation, evaluation, canonicalization) and `tramai-security` (release, minimization and projection contracts), which carries `tramai-core`.
- No dependency from `tramai-engine`, `tramai-security` or `tramai-core` production code on this module. The engine's use of the adapter is test-scoped only.

### Lifecycle ownership

- Owns no process, provider, persistence, filesystem, network or clock resources. The trusted `java.time.Clock` is supplied by the host and read exactly once per resolution.

### Thread-safety and concurrency

- The adapter instance is immutable after construction: the validated policy, digest, schema identity, scope, boundary and minimizer snapshot are fixed. Resolution is stateless and safe for concurrent use.

## Supported installation

The supported way to install a PAC-4 policy on a host is the single function
`installProviderInputPolicy(routing, base, definition, scope, minimizers, clock)`. It performs, in
order:

1. Refuses installation unless the governed topology is explicitly enabled, with nonempty
   workload-zone configuration, nonempty provider-deployment configuration and explicit
   allowed-zone pairs. Installation on a default (ungoverned) configuration fails instead of
   silently enabling raw release.
2. Captures the minimizer registry defensively (immutable); the adapter's trusted capability view
   is derived from the captured registry, so later mutation of the caller's map cannot change the
   binding.
3. Constructs and validates the `PolicyBackedProviderMinimizationPolicy` against the captured
   registry; a policy that cannot bind throws before the configuration is touched.
4. Only after successful construction calls the existing `withMinimization`, supplying the bound
   adapter and the captured registry, and returns the configured routing object.

```kotlin
val routing = installProviderInputPolicy(
    routing = providerRoutingConfiguration,   // governed topology already configured
    base = existingTrustedMinimizationPolicy, // the existing ProviderMinimizationPolicy
    definition = policyDefinition,            // one immutable validated policy
    scope = policyScope,                      // the explicit PolicyScopeRef
    minimizers = configuredMinimizers,        // the same registry the projector will use
    clock = trustedClock,
)
```

Installation requirements and cautions:

- Installation **requires governed topology**. The existing engine preserves legacy execution when
  no governed topology exists; the supported path deliberately refuses that case rather than
  demonstrating PAC on an ungoverned path.
- Installation must occur **after any required routing-configuration copies**:
  `withMinimization` mutates its receiver in place, and `copy` does not preserve the minimization
  policy or the minimizers.
- The host must **not subsequently replace the adapter or the projector configuration
  inconsistently**; the capability view and the projector registry are the same captured map.
- Deliberate misuse of lower-level trusted APIs (constructing the adapter directly with a different
  registry than the one installed) remains outside this guarantee.
- The adapter does **not** independently establish tenant isolation: the current minimization SPI
  receives no workload or tenant identity, so the host is responsible for installing the adapter
  only in the configuration to which the explicit policy scope applies.

### Failure semantics

- Invalid explicit activation fails loudly at construction with `PolicyBindingException` or an `IllegalArgumentException`; it never silently falls back to the base policy. At runtime, indeterminate evaluation, evaluation failure and any unexpected ordinary mapping failure fail closed as `MissingOrDenied`. Cancellation and interruption are never swallowed.

### Contract tests / TCKs

- Adapter composition and validation acceptance tests, fact-authority tests, and a DSL/JSON end-to-end equivalence workload in this module's test source set.
- Runtime enforcement through the real engine provider-execution and streaming boundaries is proven by test-scoped engine integration tests.

### Do not

- Do not add a second PDP, PEP, provider-selection algorithm, expression evaluator, canonicalization authority, evidence store, refusal enum or policy-management surface here.
- Do not add automatic activation, a global registry, service discovery, a filesystem watcher, remote policy retrieval or runtime policy hot-reload.
- Do not claim rule-level refusal attribution or policy-digest-to-enforcement-outcome attribution; the existing evidence carries no such fields.
- Do not add production dependencies from `tramai-engine`, `tramai-security` or `tramai-core` to this module.

### Experimental Status & Limitations (`0.7.1`)

Enrolled for `0.7.1` publication and `tramai-bom` inclusion with `maturity: experimental` and `apiStability: experimental` per accepted [ADR-023](../adr/adr-023-policy-as-code-071-preview-publication.md). No production-readiness or `stable` binary-compatibility claims apply:
- Host-managed tenant scope only (no tenant/workload identity in `ProviderMinimizationPolicy.resolve`).
- Coarse refusal attribution (`MinimizationRequirement.MissingOrDenied` -> `ReleaseRefusal.MISSING_RELEASE_POLICY`); no policy digest or rule-level runtime attribution.
- Explicit governed topology required and `ProviderRoutingConfiguration.copy(...)` does not preserve installed minimization state.

### Related architecture

- [ADR-023: Preview/Experimental Publication Scope for Policy-as-Code in 0.7.1](../adr/adr-023-policy-as-code-071-preview-publication.md)
- [PAC-4 integration plan](../design/POLICY-AS-CODE-PAC-4-INTEGRATION-PLAN.md)
- [Runtime integration contract](../design/POLICY-AS-CODE-INTEGRATION.md)
- [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)
- [ARCHITECTURE.md](../../ARCHITECTURE.md)