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

### Internal extension points

- Internal fact-snapshot factory and capability-view factory; both are derived exclusively from the authoritative runtime arguments and the configured minimizer registry. There is no entry point accepting arbitrary caller or request observations.

### Significant dependencies

- `tramai-policy` (policy model, validation, evaluation, canonicalization) and `tramai-security` (release, minimization and projection contracts), which carries `tramai-core`.
- No dependency from `tramai-engine`, `tramai-security` or `tramai-core` production code on this module. The engine's use of the adapter is test-scoped only.

### Lifecycle ownership

- Owns no process, provider, persistence, filesystem, network or clock resources. The trusted `java.time.Clock` is supplied by the host and read exactly once per resolution.

### Thread-safety and concurrency

- The adapter instance is immutable after construction: the validated policy, digest, schema identity, scope, boundary and minimizer snapshot are fixed. Resolution is stateless and safe for concurrent use.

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

### Related architecture

- [PAC-4 integration plan](../design/POLICY-AS-CODE-PAC-4-INTEGRATION-PLAN.md)
- [Runtime integration contract](../design/POLICY-AS-CODE-INTEGRATION.md)
- [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)
- [ARCHITECTURE.md](../../ARCHITECTURE.md)