# TramAI Policy-as-Code — PAC-0 Qualification Corpus

> **Status:** PAC-0 corpus accepted as the future qualification plan. Scenario definitions do not claim implementation tests or runtime proofs have passed.
> **Decision record:** [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)
> **Semantic contract:** [POLICY-AS-CODE-SEMANTICS.md](POLICY-AS-CODE-SEMANTICS.md)
> **Runtime contract:** [POLICY-AS-CODE-INTEGRATION.md](POLICY-AS-CODE-INTEGRATION.md)

Each scenario needs an independently stated expected result. The category describes what the policy language or host must express; the implementation status prevents an expressive example from being mistaken for an enforceable runtime feature.

| ID | Scenario | Qualification category | Expected semantic result | Initial implementation posture |
|---|---|---|---|---|
| S01 | Block restricted data in a global cloud | Typed facts + prohibition | A true restrictive condition contributes denial; missing classification is indeterminate | Existing provider authority already denies disallowed class/zone combinations. Do not claim DSL rule attribution unless it is evaluated |
| S02 | Allow only approved provider deployments | Membership + narrowing | Candidate set intersects existing eligible set; policy cannot create provider authority | Native constraint target; validate composition against existing PDP |
| S03 | Require PII minimisation | Registered obligation | `REDACT_PII` remains mandatory through projection or release is refused | PAC-2/PAC-3 evaluator constraint; runtime proof only in separately authorized PAC-4 when the existing handler is registered |
| S04 | Require secret minimisation | Multiple obligations | PII and secret obligations both survive composition and are applied or refused | PAC-2/PAC-3 evaluator constraint; runtime proof only in separately authorized PAC-4 when both handlers are registered |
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
| S16 | Enforce rolling transaction budget | Atomic reservation obligation | Policy requires authoritative reservation before the operation; unresolved mandatory parameters prevent a resolved constraint result; evaluation alone cannot reserve | Registered capability only; reservation service remains application-owned; generic resolution/enforcement deferred |
| S17 | Reject concurrent budget overspend | Concurrency + enforcement | Under a €50,000 limit and €36,000 prior spend, A and B each request €12,000: atomic reservation may accept A to €48,000 and must reject B; stale snapshot-only evaluation may accept both to €60,000 | Simulator/test-double scenario; no transaction engine in `tramai-policy` |
| S18 | Reject lower-scope permission widening | Restrictive composition | Lower scope cannot widen organization/environment restrictions; missing mandatory scope is not permission | Composition contract; test at the existing authority |
| S19 | Reject missing or untrusted required facts | Provenance + indeterminate semantics | Missing, stale, invalid or model-asserted facts cannot satisfy authoritative restrictions/obligations | Foundation contract; adversarial and conformance tests required |
| S20 | Re-evaluate changed provider deployment | Deployment binding + retry/fallback | A decision for one deployment cannot authorize a different fallback deployment; each attempt uses the selected deployment’s current facts | Existing transport path is the integration oracle; later runtime enforcement proof |
| S21 | Explicit PAC denial of an otherwise permitted release | Constraint composition + enforcement | A true PAC deny contributes denial even when existing release policy returns `RawPermitted` | Evaluator proof in PAC-2/PAC-3; runtime denial proof only in a separately authorized integration milestone |
| S22 | Accumulate existing and additional minimization | Constraint accumulation | Existing obligations union with PAC obligations; the result remains nonempty and no obligation is removed | Pure evaluator/composition proof first; projector/transport enforcement proof later |
| S23 | Preserve existing release denial | Restrictive composition | `MissingOrDenied` remains denial for empty, minimizing, denying, indeterminate or failed PAC results | Provider-input integration contract; existing refusal-reason attribution remains coarse |
| S24 | Isolate evaluation by boundary | Applicability target | Only rules for the explicit known target boundary are evaluated; missing facts referenced only by another boundary do not affect the result; unknown target boundaries fail; no matching rules is neutral, never permission | Model/validator/evaluator contract; host still establishes policy assignment and mandatory scope completeness |
| S25 | Reject policy-side provenance tampering | Trusted schema authority | An artifact cannot add accepted sources or weaken a fact descriptor; an unauthorized supplied source is indeterminate | Trusted-schema and evaluator adversarial proof |
| S26 | Reject incompatible schema identity | Schema ID + revision + digest | A policy validated against another schema identity/revision/content digest is rejected before evaluation | Structural/type validation and artifact compatibility proof |
| S27 | Fail on evaluation resource exhaustion | Bounded evaluation | Exceeding any configured hard limit returns an explicit failure with no partial constraints | Evaluator limit tests; no weakening or partial result |
| S28 | Distinguish optional absence from invalid supplied facts | Optionality + input validity | Absent optional fact yields false only for `isPresent`; reading its value is indeterminate; an incompatible supplied value has a distinct invalid-type indeterminate reason | Fact-resolution conformance tests |
| S29 | Defend against source mutation after validation | Deep immutability | Mutating any source collection/value after validation cannot change the validated policy or later results | Model immutability tests with mutable-source controls |
| S30 | Preserve rule-order semantics | Deterministic evaluation | Permuting rule declaration order preserves the semantic constraint/result set and matched-rule identity | Evaluator property/conformance test; stable diagnostics use canonical ordering |

## Classification rules

- **Foundation/native:** represented by the bounded expression/constraint catalog without custom execution.
- **Fact-backed:** depends on a trusted fact producer and adapter mapping; the policy language does not create that fact.
- **Capability-backed:** names a registered enforcement capability; target validation must reject missing or incompatible implementations.
- **Advanced/deferred:** requires advanced expression or runtime behavior not required by the first foundation slice.
- **Composition:** verifies that constraints from this policy remain subordinate to existing authority.

Every implementation test must identify whether it proves model/codec structure, evaluator semantics, capability compatibility or runtime enforcement. Only the last category supports a claim that the governed operation was actually prevented or enforced. Codec qualification has two separate proofs: round-trip of the PAC-2 foundation evaluator catalog, and structural serializability of representative advanced nodes without requiring their evaluators.

## PAC-0 acceptance record and deferred implementation evidence

- [x] The owner accepts each scenario's expected semantic result and classification as a future qualification plan.
- [x] S01–S04 and S18–S30 are mapped to current TramAI contract owners without claiming unsupported DSL attribution.
- [x] S09–S17 capabilities without established authoritative producers/enforcement paths remain deferred.
- [x] Positive, negative, missing/invalid and limit-exceeded cases are identified as required future fixture coverage where applicable; no executable fixtures are claimed here.
- [x] Empty-beneficiary and future-screening-time cases in the hypothetical banking example are explicit.
- [x] Foundation evaluator round-trip and advanced structural codec feasibility are separate future qualifications; neither is claimed passed.
- [x] The scenario set is accepted as coverage guidance for PAC-1's model and PAC-2's evaluator catalog before any public API signature or codec commitment is frozen.

PAC-1 model tests, PAC-2/PAC-3 executable evaluator/codec qualification, and PAC-4 runtime enforcement proof remain separate evidence obligations.
