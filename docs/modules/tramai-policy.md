# Module: `tramai-policy`

> **One-liner:** Standalone canonical policy model and declarative governance constraints.
> **Classification / maturity / publishability / release:** see [`config/quality/module-catalog.yml`](../../config/quality/module-catalog.yml) and the [module matrix](../../docs/reference/module-matrix.md)

## Architecture

### Responsibility

Owns the independent, declarative policy model and its structural vocabulary. PAC-1 contains model data only; policy authoring, validation, evaluation, serialization and runtime integration are later milestones.

### Public entry points

- Preview canonical model under `dev.tramai.policy.model`, `dev.tramai.policy.schema` and `dev.tramai.policy.expression`.
- Public signatures are preview and are not release-frozen.

### Internal extension points

- Internal defensive-copy utilities and constructor invariant helpers.

### Significant dependencies

- No production dependency on another TramAI project or external runtime library.
- Kotlin/JVM and Java library conventions supply the platform and test configuration.
- The catalogue requires a nonempty `allowedLayers` set, so its policy is not the zero-dependency authority. `verifyTramaiPolicyDependencyIsolation` is the stricter guard: it checks production compile/runtime classpaths and is wired into both `check` and `test`, which are included in required verification paths.

### Lifecycle ownership

- Owns no process, provider, persistence, filesystem, network or clock resources.

### Thread-safety and concurrency

- Policy values are immutable data; the module owns no shared mutable runtime state.

### Failure semantics

- Local identity and structural construction errors fail explicitly. Policy evaluation and enforcement failures are outside this module's PAC-1 scope.

### Contract tests / TCKs

- Focused PAC model contract and adversarial immutability tests.
- `:tramai-policy:verifyTramaiPolicyDependencyIsolation` proves no project dependency enters production classpaths.

Capability references are currently schema-scoped. PAC-1 does not model independent capability versions; the host-owned schema identity and revision define the compatibility snapshot. Independent capability versioning must be resolved before runtime integration if that milestone requires it.

### Do not

- Do not add a DSL, evaluator, semantic validator, codec, PDP/PEP integration or generic obligation handler in PAC-1.
- Do not add dependencies on TramAI runtime, security, provider, persistence, control-plane or Spring modules.

### Related architecture

- [PAC-1 implementation boundary](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md)
- [PAC-1 canonical model contract](../design/POLICY-AS-CODE-PAC-1-MODEL-CONTRACT.md)
- [ARCHITECTURE.md](../../ARCHITECTURE.md)
