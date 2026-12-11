# TramAI Policy-as-Code — PAC-0 Qualification Corpus

> **Status:** PAC-0 proposed corpus. These scenarios qualify semantics and boundaries; they do not commit every capability to the first implementation.
> **Decision record:** [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)
> **Semantic contract:** [POLICY-AS-CODE-SEMANTICS.md](POLICY-AS-CODE-SEMANTICS.md)
> **Runtime contract:** [POLICY-AS-CODE-INTEGRATION.md](POLICY-AS-CODE-INTEGRATION.md)

Each scenario needs an independently stated expected result. The category describes what the policy language or host must express; the implementation status prevents an expressive example from being mistaken for an enforceable runtime feature.

| ID | Scenario | Qualification category | Expected semantic result | Initial implementation posture |
|---|---|---|---|---|
| S01 | Block restricted data in a global cloud | Typed facts + prohibition | A true restrictive condition contributes denial; missing classification is indeterminate | Existing provider authority already denies disallowed class/zone combinations. Do not claim DSL rule attribution unless it is evaluated |
| S02 | Allow only approved provider deployments | Membership + narrowing | Candidate set intersects existing eligible set; policy cannot create provider authority | Native constraint target; validate composition against existing PDP |
| S03 | Require PII minimisation | Registered obligation | `REDACT_PII` remains mandatory through projection or release is refused | Initial provider-input proof candidate when the existing handler is registered |
| S04 | Require secret minimisation | Multiple obligations | PII and secret obligations both survive composition and are applied or refused | Initial provider-input proof candidate when both handlers are registered |
| S05 | Deny unregistered workloads | Trusted identity fact | Missing/unregistered authoritative identity cannot match as false and permit | Fact-backed; requires an authoritative workload descriptor/producer |
| S06 | Restrict production tool availability | Boundary and scope | Tool restriction narrows available capabilities only at a declared enforced boundary | Deferred from provider-input integration |
| S07 | Require approval for irreversible actions | Effect fact + approval capability | Approval is required before execution and binds to the governed operation | Capability-backed; reuse existing approval lifecycle; verify exact boundary support |
| S08 | Require approval above a monetary threshold | Exact arithmetic + approval capability | Compare exact currency-qualified amounts; no floating-point rounding; require approval above threshold | Expression candidate; approval enforcement support must be validated |
| S09 | Require two distinct reviewers | Distinct aggregation + approval capability | Count distinct authoritative reviewers and preserve all independent review predicates | Advanced/deferred until the approval authority proves this capability |
| S10 | Exclude the initiating actor from review | Trusted identity relationship | Reviewer identity must differ from authoritative initiator identity | Relationship expression + trusted facts; runtime capability not established |
| S11 | Reject expired approvals | Explicit time + temporal comparison | Compare authoritative expiry to supplied trusted evaluation time; never read the clock internally | Temporal semantics candidate; integrate only with current approval authority |
| S12 | Reject approvals for modified operations | Operation binding | Approval for a different operation digest cannot authorize execution | Reuse exact-operation approval binding; revalidate current operation before execution |
| S13 | Require screening of every beneficiary | Bounded universal quantifier | Every item must satisfy the predicate; empty-list behavior is explicit and nonempty is separately required where needed | Advanced structural expression; bounded and deferred from foundation implementation |
| S14 | Block prohibited jurisdictions | Bounded existential quantifier | Any matching beneficiary triggers the prohibition; unknown items remain indeterminate | Advanced structural expression; bounded and deferred from foundation implementation |
| S15 | Reject stale screening results | Fact freshness | A stale required screening fact is indeterminate and cannot satisfy the rule | Schema/fact-backed; trusted observation time and freshness producer required |
| S16 | Enforce rolling transaction budget | Atomic reservation obligation | Policy requires authoritative reservation before the operation; evaluation alone cannot reserve | Registered capability only; reservation service remains application-owned |
| S17 | Reject concurrent budget overspend | Concurrency + enforcement | Under a €50,000 limit and €36,000 prior spend, A and B each request €12,000: atomic reservation may accept A to €48,000 and must reject B; stale snapshot-only evaluation may accept both to €60,000 | Simulator/test-double scenario; no transaction engine in `tramai-policy` |
| S18 | Reject lower-scope permission widening | Restrictive composition | Lower scope cannot widen organization/environment restrictions; missing mandatory scope is not permission | Composition contract; test at the existing authority |
| S19 | Reject missing or untrusted required facts | Provenance + indeterminate semantics | Missing, stale, invalid or model-asserted facts cannot satisfy authoritative restrictions/obligations | Foundation contract; adversarial and conformance tests required |
| S20 | Re-evaluate changed provider deployment | Deployment binding + retry/fallback | A decision for one deployment cannot authorize a different fallback deployment; each attempt uses the selected deployment’s current facts | Existing transport path is the integration oracle; add DSL only with deployment facts available |

## Classification rules

- **Foundation/native:** represented by the bounded expression/constraint catalog without custom execution.
- **Fact-backed:** depends on a trusted fact producer and adapter mapping; the policy language does not create that fact.
- **Capability-backed:** names a registered enforcement capability; target validation must reject missing or incompatible implementations.
- **Advanced/deferred:** requires advanced expression or runtime behavior not required by the first foundation slice.
- **Composition:** verifies that constraints from this policy remain subordinate to existing authority.

Every implementation test must identify whether it proves evaluator semantics, capability compatibility or runtime enforcement. Only the last category supports a claim that the governed operation was actually prevented or enforced.

## PAC-0 exit checks

- [ ] Each scenario has an independently reviewed expected result and classification.
- [ ] S01–S04 and S18–S20 are mapped to current TramAI contract owners without claiming unsupported DSL attribution.
- [ ] S09–S17 capabilities remain deferred unless an existing authoritative producer and enforcement path are identified.
- [ ] Scenario fixtures include positive, negative, missing/invalid and limit-exceeded cases where applicable.
- [ ] Scenario set is used to qualify the foundation expression catalog before public API signatures or codec are frozen.
