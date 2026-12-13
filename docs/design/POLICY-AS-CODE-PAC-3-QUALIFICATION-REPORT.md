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
| 1. Short-circuit / nested diagnostic semantics | Qualified only at oracle level; nested propagation and diagnostic completeness unqualified | **CLOSED** — 30 diagnostic qualification tests prove the three-valued truth tables, dominance at depth, diagnostic completeness, paths, attribution and deterministic ordering |
| 2. Nested canonical ordering | Qualified only for U+E000/U+10000 rule ids; resolved obligations and codec ordering unqualified | **CLOSED** — resolved obligations/parameters and codec decode now use the canonical UTF-8 ordering authority; 11 ordering tests + 8 workload tests prove it |

## Track A — Canonical evaluation results

**Defect (before-fix evidence):** `PolicyConstraintResolver` emitted resolved obligations and
parameters in declaration order (JVM `String` order), not canonical UTF-8 order. The R4 oracle
`S12` and the qualification test `multiple constraints with multiple obligations each preserve
canonical order independently` failed at `d84d36b6` with obligations in reverse order.

**Fix:** the resolver now resolves obligations in canonical UTF-8 identifier order and parameters
in canonical UTF-8 parameter order, reusing the existing `compareByUtf8`/`compareUtf8` canonical
ordering authority. No second canonicalization authority was created.

**Additional hardening:** the constraint signature used for resolved-constraint ordering is now
**length-prefixed (injective)**, so a delimiter character (`;`, `,`, `:`, `=`) inside an identifier
or value cannot shift the boundary between components. Adversarial tests prove structurally
different constraints with delimiter-bearing identifiers/values produce distinct signatures.

**Tests:** `PolicyCanonicalOrderingQualificationTest` (11 tests) — canonical obligation order,
canonical parameter order, multiple rules/constraints independent of declaration order, delimiter
collisions, Unicode ordering boundary U+E000 vs U+10000.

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

**Documentation corrected:** the evaluator applies **strong Kleene semantic dominance** (every
operand is evaluated; a `FALSE`/`TRUE` operand decides the compound and its diagnostics dominate),
not execution short-circuiting. `POLICY-AS-CODE-SEMANTICS.md` and `POLICY-AS-CODE-PAC-1-BOUNDARY.md`
were updated to describe semantic dominance accurately.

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

- `:tramai-policy:test` — **200 tests, 0 failures** (57 new qualification tests across 4 suites)
- `spotlessCheck`, `verifyStaticAnalysis`, `verify060Architecture`,
  `:tramai-policy:verifyTramaiPolicyDependencyIsolation`, `:tramai-policy:apiCheck` — green
- `verifyPr` + exact-head CI — see the completion note posted with this report

## Commit chain (since `d84d36b6`)

- `8a9c575e` PAC-3: standalone qualification tests exposing mandatory blockers (before-fix evidence)
- `69585374` PAC-3 Track A+B: canonical ordering in resolved constraints and codec decode
- `8a18b1fc` PAC-3 Track A/B: ordering qualification tests and injective constraint signature
- `277fe4ef` PAC-3 Track C: diagnostic qualification and short-circuit doc correction
- `526ac69f` PAC-3 Track D: standalone provider-input governance acceptance workload
- `e8168965` PAC-3: formatting, explicit imports and line-length compliance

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
- [x] All existing and new mandatory qualification tests pass (200/200).
- [x] Canonical artifact and evaluation equivalence established.
- [x] No unresolved diagnostic semantics within the supported language.
- [x] Standalone end-to-end workload passes.
- [x] No baseline relaxation or weakened assertions.
- [ ] Independent review and explicit owner acceptance — **pending owner action.**