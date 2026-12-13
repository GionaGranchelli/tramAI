# PAC-3 Standalone Policy Library Corrective Qualification Report

**Date:** 2026-12-13
**Branch:** `pac3/standalone-qualification` (from merged master `d84d36b6`)
**Scope:** Close the two mandatory PAC-3 qualification blockers and establish independently
reproducible correctness of the standalone policy library.

PAC-2 remains an **experimental development baseline**. This report records the corrective
qualification evidence. It does not certify PAC-4 runtime integration, production readiness,
stable artifact compatibility or policy-module publication.

## Blocker status

| Blocker | Before | After |
|---|---|---|
| 1. Short-circuit / nested diagnostic semantics | Qualified only at oracle level; nested propagation and diagnostic completeness unqualified | **CLOSED** — deterministic left-to-right short-circuiting under strong Kleene; 30 diagnostic qualification tests prove the three-valued truth tables, dominance at depth, diagnostic completeness, paths, attribution and deterministic ordering; non-visit proven via the internal `PolicyConditionEvaluator` seam |
| 2. Nested canonical ordering | Qualified only for U+E000/U+10000 rule ids; resolved obligations and codec ordering unqualified | **CLOSED** — resolved obligations/parameters/constraints ordered by the single `ResolvedConstraintOrdering` authority (typed canonicalization + `CanonicalOrderKey`); 11 ordering + 8 workload + 12 final-correction tests prove it |

## Track A — Canonical evaluation results

**Defect (before-fix evidence):** `PolicyConstraintResolver` emitted resolved obligations and
parameters in declaration order (JVM `String` order), not canonical UTF-8 order. The R4 oracle
`S12` and the qualification test `multiple constraints with multiple obligations each preserve
canonical order independently` failed at `d84d36b6` with obligations in reverse order.

**Fix:** the resolver now resolves obligations in canonical order — UTF-8 identifier order with the
full typed canonical order key as a tie-breaker for equal identifiers — and parameters in canonical
UTF-8 parameter order, reusing the single `ResolvedConstraintOrdering` authority. No second
canonicalization authority was created.

**Additional hardening:** resolved-constraint ordering uses the canonical JSON bytes of the
constraint's typed canonical form as its order key (`CanonicalOrderKey`), so no delimiter scheme can
collide. Adversarial tests prove structurally different constraints with delimiter-bearing
identifiers/values produce distinct order keys.

**Tests:** `PolicyCanonicalOrderingQualificationTest` (11 tests) — canonical obligation order,
canonical parameter order, multiple rules/constraints independent of declaration order, delimiter
collisions, Unicode ordering boundary U+E000 vs U+10000. `PolicyFinalCorrectionQualificationTest`
(12 tests) — semantically equivalent decimals, equal-identifier obligations with exact ordered
assertions, duplicate constraints, Unicode identifiers, serialization round-trips.

## Track B — Artifact and codec equivalence

**Defect (before-fix evidence):** `PolicyJsonCodec.decode` reconstructed rules, constraints,
obligations and parameters in the order they appeared in the canonical bytes, while the encoder
emits them in canonical order. A definition declared in non-canonical order therefore did not
round-trip to a structurally equal definition. Reproduced exactly with a scratch test at
`d84d36b6`: `encode(definition)` produced canonical bytes, `decode` returned a definition in
canonical order, and `decoded == definition` was `false` for a declaration-order-permuted input.

**Fix:** `decode` now returns a definition whose rules, constraints, obligations and parameters are
in the same canonical order the canonical encoder uses. Encoding is order-independent and the
round-trip guard is unchanged; strict decoding and canonical-byte verification are not relaxed.

**Independent verifications (5):**
1. Equivalent definitions (same content, different declaration order) produce identical canonical
   artifact bytes.
2. Encode/decode/encode reproduces identical bytes.
3. Policy content digests remain stable across encode/decode.
4. Original and decoded definitions produce equivalent evaluation results.
5. Nested obligations and parameters retain their intended semantics after round-trip.

## Track C — Diagnostic qualification

**Tests:** `PolicyDiagnosticQualificationTest` (30 tests) with independent expected-result oracles:
- Three-valued `And`/`Or` truth tables (all 9 combinations) and `Not` (3 cases).
- Dominant operands before and after unresolved operands suppress diagnostics.
- Nested dominance and negation (And inside Or, Or inside And, Not of dominated Or, double negation).
- Multiple unresolved dependencies produce the expected diagnostic count.
- Equality and ordered-comparison operand diagnostics with correct paths and rule attribution.
- Compound Boolean obligation arguments with missing facts make evaluation indeterminate.
- Deterministic diagnostic ordering; no partial constraints on indeterminate evaluation.

**Documentation:** the evaluator applies deterministic left-to-right short-circuiting under strong
Kleene semantics — a `FALSE` operand decides `AND` and a `TRUE` operand decides `OR`, and the
remaining operands are not visited. `POLICY-AS-CODE-SEMANTICS.md` and
`POLICY-AS-CODE-PAC-1-BOUNDARY.md` describe this consistently with the accepted shared contracts.

## Track D — Standalone acceptance workload

**Tests:** `PolicyStandaloneAcceptanceWorkloadTest` (8 tests) — a realistic standalone
provider-input governance scenario using only the standalone policy library (no TramAI runtime
enforcement connection):
- Multiple rules and boundaries (provider + auditor).
- Nested Boolean conditions (And of sensitivity/region/category with Not operands).
- Multiple minimization constraints with multiple obligations (pii + secret) and typed string
  parameters, resolved in canonical UTF-8 order.
- Trusted, missing, stale and invalid facts: high sensitivity => Deny; low sensitivity
  non-restricted non-public => both minimizations in canonical order; restricted region => not
  minimized (False dominance); missing sensitivity => Indeterminate with no partial constraints;
  stale data category => STALE_FACT; invalid fact value => Indeterminate.
- Canonical artifact round-trip with equivalent evaluation before/after serialization and stable
  content digest.
- Auditor-boundary rule applies only at the auditor boundary.

## Verification

- `:tramai-policy:test` — **216 tests, 0 failures** (73 new qualification tests across 6 suites)
- `spotlessCheck`, `verifyStaticAnalysis`, `verify060Architecture`,
  `:tramai-policy:verifyTramaiPolicyDependencyIsolation`, `:tramai-policy:apiCheck` — green
- `verifyPr` against the actual PR base — `:tramai-policy` 216/216; `:build-logic` 57 failures are
  the pre-existing baseline families (identical to pristine master)
- Exact-head CI — see the checks on PR #640

## Commit chain (since `d84d36b6`, rebased onto `2c2be7f9`)

- `8a9c575e` PAC-3: standalone qualification tests exposing mandatory blockers (before-fix evidence)
- `69585374` PAC-3 Track A+B: canonical ordering in resolved constraints and codec decode
- `8a18b1fc` PAC-3 Track A/B: ordering qualification tests
- `277fe4ef` PAC-3 Track C: diagnostic qualification
- `526ac69f` PAC-3 Track D: standalone provider-input governance acceptance workload
- `e8168965` PAC-3: formatting, explicit imports and line-length compliance
- `dd551eb0` PAC-3: qualification report, ADR-022 acceptance records, blockers doc
- `29560a79`..`fa696865` PAC-3 final correction: short-circuit, optional absence, shared canonical
  ordering, qualification tests, measurements, lint compliance
- `ee660f6d` PAC-3 localized correction: obligation tie-breaker, exact ordered tests, FactRef
  condition, non-visit seam

## Remaining limitations (explicitly disclosed)

1. **PAC-4 runtime integration is not authorized and not implemented.** The standalone library is
   not connected to TramAI runtime enforcement; no runtime enforcement proof is claimed.
2. **Production readiness, stable artifact compatibility and policy-module publication / BOM
   inclusion remain unauthorized.** The module stays internal-only for the current version line.
3. **Advanced expression nodes** (quantifiers, temporal comparison, typed obligation arguments)
   remain deferred; the codec encodes them structurally without evaluator support.
4. **Diagnostic path granularity** is the expression path (`rules[r1].condition.left`), not the
   fact id; this is the established contract and is asserted as such.
5. **Owner-controlled merge authorization is preserved.** No autonomous merge; PAC-3 certification
   requires explicit owner acceptance on the exact reviewed head.

## Acceptance criteria status

- [x] Both mandatory qualification blockers closed.
- [x] All existing and new mandatory qualification tests pass (216/216).
- [x] Canonical artifact and evaluation equivalence established.
- [x] No unresolved diagnostic semantics within the supported language.
- [x] Standalone end-to-end workload passes.
- [x] No baseline relaxation or weakened assertions.
- [x] Independent review and explicit owner acceptance on the exact reviewed head
  `da4a36110b6a08d573ee36933977487b4143dda3`.

## Closure

PAC-3 is **CLOSED** by owner authorization on 2026-12-13. PR #640 was squash-merged at master
`28b95774`, which is recorded as the **qualified standalone Policy-as-Code development baseline**.
Both mandatory qualification blockers are closed and their acceptance evidence is preserved in this
report and in the
[PAC-3 Qualification Blockers](./POLICY-AS-CODE-PAC-3-QUALIFICATION-BLOCKERS.md).

The disclosed limitations above remain in force: PAC-4 runtime integration, production readiness,
stable artifact compatibility and policy-module publication are **unauthorized**. A PAC-4
provider-input runtime integration plan is to be prepared against the merged codebase and requires
explicit owner approval before any runtime implementation. Owner-controlled merge authorization is
preserved. No additional standalone qualification campaign is authorized unless a concrete
regression is discovered.