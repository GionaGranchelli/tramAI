# ADR-023: Authorize Preview/Experimental Publication Scope for Policy-as-Code in TramAI 0.7.1

- **Status:** proposed (pending explicit owner PAC publication approval in `R071-07`)
- **Date:** 2027-01-02
- **Task:** `R071-06` (prerequisite for `R071-07`)
- **Amends:** [ADR-022](./adr-022-policy-as-code-constraint-library.md)
- **Related:** [0.7.1 Release Scope](../roadmap/releases/0.7.1/RELEASE-SCOPE.md), [Release Compatibility Policy](../reference/release-compatibility-policy.md), [R071-06 Qualification Report](../roadmap/releases/0.7.1/POLICY-AS-CODE-QUALIFICATION.md)

---

## Context

[ADR-022](./adr-022-policy-as-code-constraint-library.md) established `:tramai-policy` (PAC-1–PAC-3) and `:tramai-policy-runtime` (PAC-4) as internal-only modules excluded from publication and `tramai-bom` during the `0.7.0` release line.

The `0.7.1`–`0.8.0` incremental roadmap (`R071-01`) designates Policy as Code for declarative provider-input governance as the primary new consumer capability in `0.7.1`, subject to technical qualification (`R071-06`) and explicit owner PAC publication approval (`R071-07`). `R071-06` has completed technical qualification on `54b5111382b31611bfe13070a3f4d2f71f1d98b3` with a **GO** recommendation.

Historical acceptance records in `ADR-022` remain untouched.

## Proposed Decision

Subject to explicit owner PAC publication approval in `R071-07`:

1. **Publication eligibility & maturity:**
   - Enroll `:tramai-policy` in Maven Central publication and `tramai-bom` with **`preview`** maturity and `preview` API stability.
   - Enroll `:tramai-policy-runtime` in Maven Central publication and `tramai-bom` with **`experimental`** maturity and `experimental` API stability.
2. **Supported public API:**
   - `:tramai-policy`: `dev.tramai.policy.{model,identity,expression,schema,dsl,facts,validation,evaluation,serialization}` as captured in `tramai-policy/api/tramai-policy.api`.
   - `:tramai-policy-runtime`: `PolicyBackedProviderMinimizationPolicy`, `PolicyBindingException`, `installProviderInputPolicy`, `ProviderInputRuntimeSchema`, and `ProviderInputRuntimeMapping` as captured in `tramai-policy-runtime/api/tramai-policy-runtime.api`.
3. **Explicitly unsupported API:**
   - `dev.tramai.policy.internal.*` classes, `@JvmSynthetic` compiler bridges (`fromValidation$tramai_policy`), and Kotlin `internal` mangled JVM members (`*$tramai_policy`).
   - Direct construction of `PolicyBackedProviderMinimizationPolicy` with a minimizer map different from the one installed into `ProviderRoutingConfiguration`.
4. **Compatibility commitments:**
   - Neither module carries `stable` binary compatibility guarantees in `0.7.1`. Per [`release-compatibility-policy.md`](../reference/release-compatibility-policy.md), every future `preview` or `experimental` API dump change requires an exact hash-bound `ACTIVE` entry in `config/quality/api-migrations.yml`.
5. **Dependency direction & installation authority:**
   - `:tramai-policy` retains zero production dependencies on other TramAI modules (`kotlin-stdlib` only).
   - `:tramai-policy-runtime` depends only on `:tramai-policy` and `:tramai-security`.
   - `:tramai-core`, `:tramai-security`, and `:tramai-engine` retain zero production dependencies on either policy module.
   - `installProviderInputPolicy` remains the sole supported installation path and requires explicit governed topology.
6. **Experimental evidence limitations:**
   - `MinimizationRequirement.MissingOrDenied` maps to `ReleaseRefusal.MISSING_RELEASE_POLICY` (PAC-4 decision `D04`); rule-level refusal attribution, policy-digest evidence fields, and per-tenant adapter isolation remain deferred to `0.7.2`+.
7. **Conditions for future maturity promotion:**
   - Promotion of `:tramai-policy-runtime` beyond `experimental` requires rule/digest-level refusal attribution (`0.7.2`), mutation ratchet enrollment, and multi-release API stability evidence.

## Consequences

- Preserves backward compatibility for `0.7.0` consumers who do not adopt Policy as Code.
- Enables `R071-07` enrollment and `R071-08` published-artifact consumer verification once the owner grants explicit approval.
- Does **not** authorize `0.7.1` publication on its own; owner PAC approval (`R071-07`) and release approval (`R071-10`) remain separate mandatory gates.
