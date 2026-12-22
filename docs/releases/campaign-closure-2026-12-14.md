# TramAI release closure and governance baseline

**Audit date:** 2026-12-15 (historical snapshot)<br>
**Master audited on that date:** `aef6ccea752ce0321f464291ad84694d54f57510`
**Release-cut PR:** [#633](https://github.com/GionaGranchelli/tramAI/pull/633), head `d00106758de4cfc3d661e84a869a4f5eaeca9063`
**Documentation reconciliation PR:** [#650](https://github.com/GionaGranchelli/tramAI/pull/650), latest completed CI evidence reviewed at head `cafb3a85696ec4eaf4e5ead56e8d36fa339d53c5`.

## Current 0.7.0 release status — 2026-12-21

The audit and RC6 qualification below are historical records of their stated dates. Their
then-current statements that 0.7.0 was not tagged or published are superseded by this update.
The immutable `v0.7.0` tag points to `fe577ef8ec60f7fc0d4fb7f782aa2102b33b2c5e`. The public
[GitHub Release](https://github.com/GionaGranchelli/tramAI/releases/tag/v0.7.0) was published on
2026-12-21. Its notes identify the published modules and preserve the declared XR1, deployment
isolation, dashboard distribution and certification limitations. The tagged publish workflow
completed successfully in [run 50333829896](https://github.com/GionaGranchelli/tramAI/actions/runs/50333829896).
No Sonatype Portal deployment ID is recorded here because none was verified.

Direct requests to Maven Central for the POMs of `tramai-core`, `tramai-bom`, `tramai-engine`,
`tramai-platform`, `tramai-server`, `tramai-standalone` and `tramai-openai` at version `0.7.0`
returned HTTP 200 on 2026-12-21. This confirms those checked coordinates only; it does not
independently qualify every published module. The tag's release metadata date remains 2026-12-10;
that is distinct from the public GitHub publication timestamp.

The previously recorded #416 deployment-isolation limitation and the PAC and Studio 3.0 scope
limits remain in force. This status update does not change the 0.7.0 release scope or claim those
risks are closed.

## CLEAN-01A technical closure evidence — 2026-12-22

**Technical acceptance: VERIFIED at master `93a0c1617763ed6351b6c0f26e109bd8a303828d`.** The
external consolidation-board synchronization remains an explicitly deferred administrative update.

| Acceptance item | Evidence and disposition |
|---|---|
| #650 release/PAC documentation | **VERIFIED:** #650 merged at `8ead197c6b81257caa6d01593465659f44a73277`; all 20 exact-head checks passed; no review findings. Historical PAC, Studio and deployment-isolation limitations remain recorded. |
| Release and immutable tag | **VERIFIED:** public `v0.7.0` GitHub Release published 2026-12-21; publish run `50333829896` succeeded; tag still peels to `fe577ef8ec60f7fc0d4fb7f782aa2102b33b2c5e`. No Sonatype deployment ID is claimed. Maven Central returned HTTP 200 for the seven checked POM coordinates listed above; tag and artifacts were not changed by cleanup. |
| #665 metadata | **VERIFIED:** merged; master reports `0.7.1-SNAPSHOT`; tag metadata remains `0.7.0`. |
| #633 release branch | **VERIFIED:** merge `4b7940bf3858a5b7667a2fbbb8137eb350bac238` is on `release/0.7.0`, not master; `PersistedDtosCoverageTest.kt` is present there. |
| #667/#670/#668 sequence | **VERIFIED:** merged in the authorized order at `b974490d`, `7580ba68`, and `3a2733d0`; exact-head checks passed. |
| TypeScript 7 regression | **VERIFIED:** TS 7.1.2 caused `vue-tsc`/`@volar/typescript` to import the no-longer-exported `typescript/lib/tsc` path; `@volar/typescript@2.4.33` also declares an optional `<7` peer. Updating vue-tsc alone did not fix typecheck. TS 6.0.3 was the smallest tested compatibility change: one dependency version in `package.json` and its lockfile. `npm ci`, typecheck, 17 frontend files/203 tests, build, and full `verifyPr` passed on the candidate. PR #671 merged at `93a0c161`; its 27 exact-head checks passed after one failed scanner shard was rerun. The first attempt’s failure was Maven Central HTTP 429 downloading JaCoCo. |
| Post-merge master | **VERIFIED:** CI run `50922718686`, Architecture Authority `50922718741`, and Independent Gate Enrollment Audit `50922718764` all succeeded on exact master `93a0c161`. Master’s compiler dependency contract shard passed. |
| Compiler baseline c7 investigation | **VERIFIED:** isolated c7 passed on pristine `3a2733d`; a direct missing-baseline invocation failed closed as expected. Two full `verifyPr` runs failed c7 while `/tmp` had no free inodes; the nested Kotlin compiler reported `FileSystemException: ... dirty-sources.txt: No space left on device`. **VERIFIED:** c7 passed in the full 1,297-test build-logic suite on `93a0c161` when the JVM temp directory was moved outside the checkout, and the final canonical `verifyPr` passed. A first temp-directory retry put fixtures inside the checkout and caused unrelated T14b to pass unexpectedly; moving temp outside the repository fixed that fixture as well. This establishes an environmental inode-exhaustion failure, not a c7 or product regression. No assertion, timeout or gate was changed. |
| Branch cleanup | **VERIFIED:** the approved and execution inventories each contain 248 exact branch/SHA pairs, all marked deleted and verified absent. Initial remote branch count was 282; the post-cleanup inventory was 32 before PR #672 opened. With #672's documentation branch open, 33 remote branches are present. No skipped branches or deletion failures are recorded. |
| PR disposition | **VERIFIED:** initial open count 10; current open count 4. #646/#650/#665/#667/#668/#670/#671 are merged; #647–#649 and #666 are closed/superseded; #666 was closed as obsolete with reference to #671. #669 remains actionable independently. #663 is deferred; #651/#654 are blocked by owner signing configuration. |

### Remaining ownership and administrative items

- **#669 — actionable, independent of CLEAN-01A:** Router 5.7.5 requires Vite 7.3+ while master uses Vite 6.4.6. A local candidate on branch `fix/vue-router-4.6.5` at `455bc3e870c304e4986284e851a6cafb7aebe801` changes only the manifest and lockfile to Router 4.6.5, compatible with Vue 3.5.47, Pinia 4.1.0 and Vite 6.4.6. `npm ci`, typecheck, all 203 frontend tests, build and canonical `verifyPr` passed. An earlier full gate had one TestKit failure from transient Maven Central DNS; the same test class passed on both candidate and pristine master, then the full candidate gate passed. The candidate remains local and has no exact-head remote CI yet. No merge is authorized.
- **#663 — deferred:** keep unmerged pending owner architectural disposition. The published platform POM already declares tramai-server at compile scope; #663 also formalizes that artifact/API for future master releases. No named external consumer requirement is documented. Existing v0.7.0 tag/artifacts remain untouched.
- **#651/#654 — blocked by owner configuration:** configure protected environment `tramai-release`, required reviewers and allowed refs `chore/0.7.0-release-cut` and `v*`; supply the nine `TRAMAI_RELEASE_*` secrets and two public-key/fingerprint variables specified in #654; independently verify the public key and fingerprint. Do not place private signing material in chat, logs or repository files. #654 is canonical.
- **Board synchronization — deferred administrative action:** repository tracking is the temporary source of truth. No attempt to access the unavailable board is repeated here.

## CLEAN-02 first proposed implementation — local publish dry-run deduplication

The read-only workflow/task audit used current master `93a0c161`. The aggregate dry-run produced 1,392 root task paths (the graph-only invocation excluded `:build-logic:test` to avoid executing included-build tests; it is not verification evidence). Task wiring and artifact consumers establish these duplicates:

```text
BEFORE
Process 1: verify060MaintainabilityRelease
  ├─ verifyPublishedLocalArtifacts → catalog module Maven Local publications
  └─ verifySovereignRuntimeReleaseCandidate
       ├─ verifySovereignRuntimePublication
       ├─ verifySovereignRuntimeSignedBundle
       │    ├─ Maven Local + dedicated file-repository publications
       │    └─ bundle-manifest.json
       └─ verifySovereignRuntimeConsumerSmoke
            └─ verification-repository closure → consumer test
Process 2: verifySovereignRuntimePublication      [duplicate graph]
Process 3: verifySovereignRuntimeSignedBundle     [duplicate output-producing task]
Process 4: publishToMavenLocal                     [broader module set]
Process 5: Spring Boot smokeTest                   [distinct]
Process 6: sovereign consumer test                 [same test/repository as process 1]

PROPOSED AFTER
Process 1: verify060MaintainabilityRelease         [same full authority/artifact graph once]
Process 2: publishToMavenLocal                     [retain pending internal-module consumer proof]
Process 3: Spring Boot smokeTest                   [retain]
```

**First CLEAN-02 PR proposal:** workflow-only deletion of standalone `verifySovereignRuntimePublication`, `verifySovereignRuntimeSignedBundle`, and duplicate sovereign consumer-test invocations from local-dry-run. Keep aggregate and all outputs, signing checks, dedicated repository validation and consumer evidence. Keep top-level `publishToMavenLocal` because it publishes five internal modules outside the aggregate catalog and their consumer relevance is not disproven. Keep the distinct Spring smoke and any RC5 architecture check. Before/after exact-head CI must confirm unchanged artifacts, manifest checksums and smoke results, then measure local-dry-run time. No workflow change is made before CLEAN-01A closure.

CI timing baseline (three comparable successful 16-job master runs): critical-path spans 180s, 242s, 186s (median 186s); workflow durations 187s, 249s, 193s (median 193s). Run creation to first job start was about six seconds, a proxy for queue time. Outliers were static-safety contract tests at 544s and compiler-warning quality at 1,025s. These merit diagnosis but do not by themselves prove duplicated work.

## RC6 final qualification addendum — 2026-12-15

This addendum supersedes the earlier candidate-specific release and #416 dispositions below where they differ. It records the exact final local candidate and the latest remote evidence; it does not authorize publication.

**Candidate:** `d27c37fa9254ac372c7212ee86ecc66943b6d461` (`rc6/final-candidate-truthful`), based on release baseline `a0b097ec8858ce2f17a46dfa888a1274aca605bd`. It contains release workflow/evidence, metadata and documentation corrections only: 16 files, +691/−36; no production module source, public API dump, module catalogue, BOM, or build-logic source changes. The branch is local and unpushed. PR #633 remains open and dirty against master; no tag or 0.7.0 artifact is published.

**Canonical gate — FAILED with a reproduced host limitation.** On Corretto 21.0.5, the exact command `./gradlew verifyPr --no-configuration-cache --no-parallel -PchangeClass=ci-workflow -PchangePolicyBase=a0b097ec8858ce2f17a46dfa888a1274aca605bd` ran 1,296 build-logic tests and failed only `CompilerWarningsBaselineModelTest.compiler boot failure fails closed()`. The fixture writes to hard-coded `/tmp`; this host reports zero free `/tmp` inodes and the test fails with `FileNotFoundException`. A matched release-base control reproduces the same failure identity and cause. The other six sovereign archive tests pass when their temporary root is redirected. `CompilerWarningsWiringTest` (C7) passes 17/17 on d27. Do not claim `verifyPr` passed; the test defect/environment interaction remains unresolved at the gate level.

**Documentation contract — VERIFIED** on d27 with Corretto 21.0.5: `./gradlew verifyModuleDocContract --no-configuration-cache --no-parallel` succeeded. The release scope manifest and complete gate log are retained at `/home/gionag/tmp/rc6-release-scope-manifest.md` and `/home/gionag/tmp/rc6-d27-verifyPr.log` in the qualification workspace.

**Issue #416 — bounded project scope, no deployment-isolation claim.** Owner-merged PR #631 (`61226afccd480499ec9d87f75675ec3796bf982e`) records bounded acceptance; PR #628 (`7b8bf517e450220aac2fa93d91e1cee56005e`) documents the operational assumption and future identity-key scope. The effective normal key is `(teamId, projectId, workflowName, idempotencyKey)`. No unique project-to-`WorkloadDeploymentIdentity` mapping is proven or enforced, and the platform service has no such guard. Therefore 0.7's accepted contract is project-scoped idempotency under one logical deployment per store as an operating limitation; it does not guarantee deployment-level isolation. Sharing one store across deployments is unsupported and can collide. Multi-deployment support requires a trusted deployment identity in scope or an enforced binding before that contract is claimed.

**Publication blocker — platform dependency closure.** `tramai-platform:0.7.0` is in the publication catalogue/BOM, while its runtime POM depends on internal-only `tramai-server:0.7.0`. The exact d27 external staged-consumer probe cannot resolve that dependency from the staged repository or Maven Central. Owner decision is required to close/package the dependency, remove platform from the 0.7 publication/BOM, or defer release. No catalogue or BOM edit has been made.

**Signing and remote CI — incomplete.** Local signing verifier and fixture tests pass, but there is no production-key signed bundle or trusted remote dry run. GitHub has no `tramai-release` protected environment; an authorized trusted release environment and credentials are prerequisites. PR #651's rerun still fails static-analysis contract tests and architecture dependency resolution; PR #650's rerun likewise fails static-analysis contract tests and architecture, and its sovereign workflow cannot resolve blank-version Spring dependencies. These are remote failures and are not represented as local passes.

**Disposition:** NO-GO to publish. Required owner decisions are the platform publication/dependency scope and, after qualification blockers are closed, approval of the immutable release SHA and tag/publication. No remote publish, tag, or merge was performed.

Evidence labels in this report follow the repository protocol: **VERIFIED** means reproduced at the stated source or exact commit; **FAILED** records a failed command/check; **NOT RUN** and **NOT APPLICABLE** are explicit.

## Executive verdict

**NO-GO for publishing 0.7.0 today.** The safest release scope is the previously certified RC5 line, prepared as candidate `d00106758de4cfc3d661e84a869a4f5eaeca9063`. Its exact-head GitHub checks passed. The uploaded artifact files and bundle repository checksums verify, but the manifest says `signaturesPresent=false`, and the signed-bundle task explicitly skipped signature validation because no signing key was configured. Publication remains incomplete: `remotePublish=false`, `tagCreated=false`, no `v0.7.0` GitHub release exists, Maven Central returns 404 for the core and BOM 0.7.0 POMs, and consumer smoke resolves from local Maven staging rather than Central. PR #633 remains open and conflicting against newer master. **Owner authorization is required** to select the release commit and authorize a tag/publication; this report does not authorize either.

| Workstream | Disposition | Remaining requirement |
|---|---|---|
| 0.7.0 release | **CONDITIONAL CANDIDATE / NO-GO TO PUBLISH** | Resolve exact release-commit/branch procedure; complete signing and post-publication external consumer checks; owner authorization. |
| PARS | **UNIDENTIFIED; no release dependency identified/evidenced** | No PARS dependency on the selected RC5 release scope is evidenced in available artifacts. The authoritative source remains unavailable, so the campaign's own requirements and broader dependencies cannot be fully assessed. |
| PAC-0–4 | **EXPERIMENTALLY CLOSED** | Keep unsupported capabilities and publication limits explicit; PAC-5 requires future authorization. |
| Studio 3.0 | **SOURCE CAMPAIGN CLOSED; internal-only** | External dashboard artifact installation is not an acceptance target under the owner’s internal-only distribution decision. |
| Governance findings | **CLASSIFIED BELOW** | Preserve bounded-risk disclosures; defer approved future work to its stated track. |

## Ground-truth baseline

| Ref or artifact | Exact state | Evidence and meaning |
|---|---|---|
| `origin/master` | `aef6ccea752ce0321f464291ad84694d54f57510` | **VERIFIED** by `git rev-parse origin/master` after fetch. Includes the merged Studio 3.0 and PAC-0–4 work. |
| `origin/release/0.7.0` | `a0b097ec8858ce2f17a46dfa888a1274aca605bd` | **VERIFIED**. Promoted to master through PR #400. |
| PR #400 integration | merge `3a3cfc80ff5c52f05b088ab5c7e0b9e56b5931f3`, merged 2026-12-09 | **VERIFIED**. Exact PR checks show every required release gate successful; GitGuardian was neutral. The RC5 record had stale “IN PROGRESS” wording; this report and the linked correction update it. |
| PR #633 candidate | head `d00106758de4cfc3d661e84a869a4f5eaeca9063`, original base/merge-base `3a3cfc80ff5c52f05b088ab5c7e0b9e56b5931f3` | **VERIFIED.** All exact-head checks passed (CI run `48432391628`, sovereign RC `48432391626`, architecture `48432391640`, independent gate `48432391630`, maintainability `48432391632`). Candidate tests ran on JDK 25; architecture and maintainability ran on JDK 21, matching the documented supported matrix. Run `48432391626` artifacts were downloaded: release index has 48 entries whose file sizes and SHA-256 values all match; bundle manifest lists 21 modules and its 510 repository paths/checksums all match. Manifest explicitly records `signaturesPresent=false`, `remotePublish=false`, and `tagCreated=false`. PR remains open; current GitHub state is `CONFLICTING` / `DIRTY` against its advanced base. |
| Current master vs candidate | common base `3a3cfc80…`; master adds 277 files, `38,644` insertions and `2,334` deletions compared with candidate | **VERIFIED** by `git diff --stat d001… aef…`. This includes Studio, PAC, API registry and other subsequent work. It is not part of the RC5 candidate scope. |
| Local release-cut checkout | `/home/gionag/orca/tramAI` at `895e28eec159441cd31f806b9934e54d39809d33`, two commits ahead of `origin/chore/0.7.0-release-cut` | **VERIFIED**. Those commits add Studio dashboard work beyond PR #633. The pre-existing deletion `ngrok-v3-stable-linux-amd64.tgz` is user data and was left untouched. |
| Release tags and hosted releases | no `0.7.0` tag; GitHub releases list ends at `v0.6.0` | **VERIFIED** by `git tag --list '*0.7.0*'` and `gh release list`. |
| Maven Central | `dev.tramai:tramai-core:0.7.0` and `dev.tramai:tramai-bom:0.7.0` POMs return HTTP 404 | **VERIFIED** by direct GET to the canonical Maven Central repository. |

### Release strategy decision

Choose **strategy 1: release the already-qualified RC5 scope**, subject to completing its publication evidence. Do not absorb PAC, Studio 3.0, or later master changes into 0.7.0. The RC5 scope has an exact integration promotion and passing candidate gates; current master has a much larger scope and its latest CI and architecture runs fail in environment/dependency resolution. Requalifying that expanded tree would add risk and work without an approved release-contract change.

This choice does not imply that PR #633 can be merged as-is. The exact candidate SHA is qualified by its remote checks, but the PR is dirty against current master. The release owner must choose an authorized release procedure that preserves the certified tree and does not silently rebase new functionality into it. Any change to the candidate commit requires fresh exact-head qualification.

**Release-commit relationship:** `d0010675` has parent `3a3cfc8`, which is already in current master; `d0010675` itself is not an ancestor of current master. Its only commit after that parent changes release metadata and documentation across 11 files (71 insertions, 19 deletions; no runtime source). The candidate tag workflow accepts `v*`, validates that the tag matches `tramaiVersion=0.7.0`, and selects remote-release mode on tag events. It does not check commit ancestry. Therefore, a tag at `d0010675` could avoid merging/rebasing PR #633 onto expanded master, but it would publish a commit that is not itself merged to master. **Owner must explicitly decide whether that release-line procedure is acceptable.** If the owner requires the released SHA to be on master, preserving the old RC5 scope is not a simple merge: resolving against current master would require new exact-head qualification for the expanded tree. No tag or publication has been performed.

### Release execution procedure

1. Owner records the selected immutable candidate SHA and explicitly decides whether release tagging at the unmerged candidate commit is acceptable. Do not merge PR #633, create a tag, or publish before that decision.
2. If approved, preserve `d0010675` without rebasing onto current master. Confirm `gradle.properties` is `0.7.0` and the publishable module set still excludes internal modules. The exact candidate artifact manifest and checksums are verified above; signatures are absent.
3. Complete the missing signed-artifact qualification with the release signing key and verify the signing key is published to the keyservers required by `publish.yml`. Retain exact-head CI evidence and signatures.
4. After explicit owner authorization, create `v0.7.0` at the approved exact SHA. The tag event itself selects remote-release mode and sets release confirmation; the workflow checks tag/version equality and fails closed unless repository, signing, and Sonar secrets are present. Do not substitute a local dry run for publication evidence.
5. Verify the Central Portal release and signatures, then resolve the released core/BOM and representative modules in a clean external consumer with no local Maven repository. Record JDK 21 and 25 support evidence separately from source-project tests.

Steps 1–5 are a **proposed execution sequence**, not actions already performed. Publication secrets and external Central resolution are unavailable until the authorized release pipeline runs.

## Workstream status matrix

| Workstream / owner | Status and exact evidence | Next action |
|---|---|---|
| Track A — Release closure / orchestrator | RC5 promotion `a0b097e` → master merge `3a3cfc8`; PR #633 `d001067` exact-head checks all passed. On exact candidate `d00106758de4cfc3d661e84a869a4f5eaeca9063`, JDK 21 `verify060Architecture`, `verifySovereignRuntimePublication`, `verifySovereignRuntimeSignedBundle`, `publishToMavenLocal`, Spring Boot `smokeTest`, and sovereign verification-repository consumer `test` all passed locally. The signed-bundle task had no signing credentials; the manifest remains `signaturesPresent=false`. This is **REMOTELY and LOCALLY VERIFIED**, not externally published or signed. | Owner selects immutable commit and authorizes release; complete signing and Central consumer proof. |
| Track B — Studio 3.0 / `/root/studio_audit` | PRs #634 (head `880aa04`, merge `2c2be7f`), #642 (`37b088a` → `5c85722`), #643 (`493979c` → `b59a33b`), and #644 (`c994190` → `c06d887`) are merged; their check rollups had no failures (one neutral check on #642 and #644). Current master is `aef6cce`. Source E2E, graph/waterfall projections, protected payload disclosure, and JDBC V1–V13 upgrade proof are recorded in the readiness report. Dashboard catalogue remains `internal`. | Keep internal distribution decision; retain source proof and explicit non-claim of published-dashboard installation. |
| Track C — PAC / `/root/pac_audit` | PRs #636–#641 are merged: merge SHAs `062da8d`, `6bbb597`, `1754ba3`, `d84d36b`, `28b9577`, and `6c1c684`. Their exact check rollups were successful. ADR-022 records PAC-0 acceptance and bounded later authorizations. PAC-3 standalone and PAC-4 provider-input reports define experimental qualification scope. `tramai-policy` remains isolated; `tramai-policy-runtime` is internal-only and outside the 0.7 BOM/publication. | No PAC-5, visual editor, stable API or publication without new authorization. Preserve limitations in the linked docs reconciliation. |
| Track D — PARS / `/root/pars_ground_truth` | No authoritative specification found in tracked repository files, local attachment names/content, Git branch names/history, or GitHub issue/PR search. Two archived Codex session records matched only within encrypted `encrypted_content` strings; they provide no readable specification or acceptance evidence. **Unidentified**, not “complete” and not inferred. No dependency on the selected RC5 release scope is identified/evidenced; the missing source prevents full campaign requirements and dependency analysis. | Owner may identify the source location if PARS denotes an intended active campaign; no release dependency is established by available evidence. |
| Independent governance review / `/root/governance_review` | Specialized governance review classified #524, #416, #510, #635, #571 and #347; current issue bodies and RC5 certification were rechecked on 2026-12-14. | Continue only the already-approved work; no gate or baseline relaxation. |

### Local campaign worktrees

The repository currently has clean, retained worktrees for the merged Studio tracks and a separate normal Git clone for the RC candidate. These are local snapshots, not evidence that agents are still working or that their unmerged commits were accepted. No other worktree was deleted or reset.

| Local ref | State relative to current master | Campaign disposition |
|---|---|---|
| `/home/gionag/orca/workspaces/tramai-studio3-track-a` `493979cd` | Clean; exact PR #643 head | Merged as `b59a33b`. |
| `/home/gionag/orca/workspaces/tramai-studio3-track-b-current` `c994190` | Clean; exact PR #644 head | Merged as `c06d887`. |
| `/home/gionag/orca/workspaces/tramai-studio3-track-c` `37b088ac` | Clean; exact PR #642 head | Merged as `5c85722`. |
| `/home/gionag/orca/workspaces/tramai-studio3-integration` `e75fee67` | Clean; 10 commits ahead and 7 behind `origin/master`; no PR | **Unqualified local candidate.** It adds 106 lines to `KtconfReimbursementObservabilityIntegrationTest` to bind a host-authorized payload read to the observed governed attempt/scope. Its local readiness note claims a targeted pass but does not pin that run to `e75fee67`; its combined `verifyPr` record is unresolved and lacks a same-base comparison. This test enhancement is not required to claim the merged `DashboardControlPlaneReleaseProofE2ETest` source proof and is not included in the 0.7 release candidate. Do not promote it without exact-head qualification and review. |
| `/home/gionag/orca/workspaces/tramai-studio3-track-b` `9c9bc5ff` | Clean; 7 ahead and 7 behind `origin/master` | Diverged local record of the same Studio integration campaign; no PR or accepted final qualification. |
| `/home/gionag/orca/workspaces/tramai-studio3-track-c-current` `c4479bce` | Clean; 7 behind `origin/master` | Historical pre-PAC integration-plan snapshot; superseded by merged PAC-4 PR #641. |
| `/home/gionag/orca/workspaces/tramAI/dashboard-3.0` `9498c0cf` (`feat/dashboard-3.0-phase1`) | Clean; 5 local commits ahead of its tracking ref and 10 behind `origin/master`; PR #634 merged at a different head `880aa04`. | **Unqualified local-only candidate.** Its local-only commits add `GovernedRunScope`, governed attempt-observation storage and a JDBC V13 migration, among other Studio changes. They are absent from current master and no open PR or exact-head qualification was found. These changes are not evidence for the merged Studio closure or 0.7 release. Do not promote without scope review, exact-head verification and an authorized PR. |
| `/tmp/tramai-release-candidate-normal` `d0010675` | Clean normal Git clone | Exact PR #633 release candidate used for the December 15 local release checks; no tracked source changes. |

The selected merged Studio line is closed for its internal-only scope. The additional local integration test remains a separate unqualified candidate, not a hidden claim of merged or release-qualified evidence.

### PAC-0 through PAC-4 boundaries

**VERIFIED in merged records and qualification reports:** PAC-0 is the accepted contract; PAC-1 establishes the canonical model/module; PAC-2 is an experimental DSL, validator, evaluator, codec and conformance baseline; PAC-3 separately qualifies the standalone library; PAC-4 separately qualifies the experimental provider-input adapter. The canonical policy representation and evaluator remain in `tramai-policy`. The runtime adapter adds constraints through existing provider-input authorities; existing denial/minimization restrictions are preserved, and facts are mapped from the trusted host configuration. Policy evaluation is not itself proof of enforcement.

PAC remains limited: no automatic activation, watcher, remote retrieval or hot reload; no generic obligation engine; no policy-specific audit attribution; no stable artifact/API or 0.7 publication. The qualification reports explicitly bound supported schema, facts, obligations, and runtime behavior. PAC-5 is unauthorized.

### Studio 3.0 qualification boundary

**VERIFIED:** Studio source functionality and server integration are merged. The secure workflow/JDBC/payload tests establish source-project behavior, including authorization, redaction and schema-upgrade handling. These tests are not a clean external application install against published dashboard artifacts. The dashboard is intentionally `internal`, so external dashboard installation is **NOT APPLICABLE under the current distribution decision**, not an unreported pass. Its integration in a published consumer is not claimed.

**VERIFIED — frontend dependency security on exact master `aef6ccea752ce0321f464291ad84694d54f57510`:** with npm `10.9.7`, `npm audit --omit=dev --json` and `npm audit --json` both exited `0`; the production-only and complete installed trees each reported zero vulnerabilities. This confirms the dashboard dependency remediation in PR #643 on the audited tree; it does not qualify the currently open optional Dependabot upgrades (#645–#649).

## Security, architecture and maintainability findings

| Finding | Current classification | Release impact |
|---|---|---|
| #524 — enforcement-origin attestation | **Owner-deferred bounded limitation.** 0.7 evidence uses `DECLARED` provenance; it does not authenticate the producer or prove the sink’s origin. RC5 records the bound and defers attestation. | Not a blocker for the bounded RC5 contract while claims remain `DECLARED`. Treat any stronger provenance/compliance claim as blocked on attestation. |
| #416 — workflow idempotency scope | **Conditional release blocker for publishing `tramai-platform` until its boundary is ratified.** RC5 certificate §2.2 ratifies the one-configured-deployment/per-context-store envelope for `tramai-server` only; it explicitly says this does not establish one deployment per platform project, that `TenantWorkflowRunStores` only isolates `(teamId, projectId)`, and that #416 stays open until the platform boundary is explicit or keys are deployment-scoped. `tramai-platform` is release-included, but `PlatformWorkflowService` accepts no `WorkloadDeploymentIdentity`; `Project` and `platform_project` carry no deployment binding; and there is no runtime guard against multiple deployment identities sharing a project store. PR #628 documents an operational assumption and future 0.8 identity-key resolution; it adds no enforcement. **Recommendation:** because #416 is deployment-scoped, require trusted `WorkloadDeploymentIdentity` in the store scope or a fail-closed one-project-to-one-deployment binding before claiming that guarantee. Project-scoped semantics are acceptable only if the owner explicitly ratifies the weaker contract and the release docs state that same-project deployments are not isolated; alternatively defer `tramai-platform` from publication by owner authorization. No production API/data-model change is made without a trusted identity source and contract decision. |
| #510 — integration-aware API migration authority | **Future architecture prerequisite**, not an unsatisfied 0.7 feature. The owner rejected relaxing migration authority; the required integration-aware verifier must preserve historical transition proofs. | No runtime release blocker on the RC5 line. It is relevant to future cross-line promotion and to reconciling PR #633 with current master. |
| #635 — global-state scanner false positives | **Analyzer measurement defect / 0.8 baseline migration.** Current source-text inventory can classify instance fields as process-global; accepted deviations can overstate findings. Production behavior is unaffected. No same-PR production/analyzer or ceiling change is authorized. | Not a blocker for the smaller RC5 candidate, whose exact maintainability gates passed. It undermines measurement precision for expanded Studio scope until the separate analyzer remeasurement. |
| #571 — KTConf demo reproduction | **Unresolved external reproduction.** The library fix is in the release line; the demo’s stale vendor pin and broken local tree prevent proving the original report end-to-end. | Not a demonstrated 0.7 library defect or release blocker; demo-side owner input and rerun remain outstanding. |
| #347 — compiler-warning collection hardening | **P3 maintainability debt.** Proposed classpath snapshotting and explicit sort; bounded parallelism and fail-closed propagation are already specified. | Not a release blocker; do not broaden RC5. |
| Current master CI/architecture | **FAILED on exact current master `aef6cce`.** CI run `49319508890` has the same 15 static-analysis contract test failures and assertion signatures as PR #650's exact-base/head artifacts; matched artifact comparison shows identical test identities and first-line messages. A local JDK 25.0.5 rerun on this exact master was started with `--rerun-tasks` but did not complete: the test worker remained blocked reading a nested Gradle process pipe, so it is **NOT RUN to completion** and does not change the CI classification. Architecture run `49319508940` fails resolving the Jackson `2.18.3` BOM from Maven Central. | Blocks certifying the expanded master strategy now. Does not invalidate passing RC5 exact-head evidence. No gate was weakened. |
| PR #650 docs CI | **FAILED** on exact head `cafb3a85696ec4eaf4e5ead56e8d36fa339d53c5`. CI run `49460376648`, architecture `49460376650`, and sovereign validation `49460376666`: 3 failures, 17 passes, no pending checks. Static-analysis contract run `49460376648` failed 15 of 25; downloaded JUnit artifacts compare equal by test identity and first-line failure message to prior PR head `a5cf2d5e` and exact-master run `49319508890` (**matched artifact comparison**). Architecture failed resolving the Jackson 2.18.3 BOM, matching exact-master architecture run `49319508940`. Sovereign validation failed because Spring OAuth resource-server and Spring Boot test dependencies resolved with blank versions, matching prior PR-head failures. **Matched local evidence:** On prior exact docs head `90489ebc` and pristine base `aef6ccea`, the same sovereign workflow task/properties passed under OpenJDK 25.0.5 with a fresh Gradle user home. Corretto 21.0.5 `verifyPr --no-configuration-cache --no-parallel -PchangeClass=documentation -PchangePolicyBase=aef6ccea752ce0321f464291ad84694d54f57510` passed on exact commit `cafb3a85`. No production or gate change is justified. | PR #650 remains open and unstable. Static-analysis and dependency failures match exact-master/prior-head evidence; no merge performed. |

## Dependency graph and critical path

```text
RC5 certification and PR #400 promotion (complete)
                 │
                 ├── exact candidate PR #633 checks at d001067 (passed)
                 │        ├── signing / signed-bundle proof (open)
                 │        ├── owner chooses release SHA and authorizes tag/publish (open)
                 │        └── Central publication → clean external consumer proof (open)
                 │
PAC-0 → PAC-1 → PAC-2 → PAC-3 (experimental standalone, closed)
                              └── PAC-4 (experimental runtime adapter, closed)
                                   └── PAC-5 (unauthorized / deferred)

Studio PR #634 + #642 + #643 + #644 (merged, source-qualified)
                 └── external dashboard artifact install is excluded by internal-only policy

PARS unidentified ── no dependency on selected RC5 scope identified/evidenced; campaign-wide assessment limited by unavailable specification
```

The immediate release critical path is candidate disposition → signed artifact qualification → owner authorization → tag and remote publication → external Central resolution. PARS is not a demonstrated release dependency on available evidence; its unavailable specification limits campaign-wide assessment but does not add a known RC5 release blocker.

## Release-process simplification

- **Keep:** one immutable candidate SHA; version/catalogue checks; architecture, maintainability, sovereign runtime, API compatibility, zero-egress and security gates; signed provenance; post-publication resolution from Central; exact JDK evidence. These protect different properties and cannot be replaced by a single broad test task.
- **Simplify safely:** use the exact candidate SHA as the join key across CI, SBOM, signature, publication and consumer evidence. `verify060MaintainabilityRelease` already wires the sovereign release-candidate, verification-repository closure and consumer smoke authorities; `.github/workflows/publish.yml` then invokes standalone sovereign publication, signed-bundle and local-publish tasks in later Gradle invocations. Review the workflow's task graph and remove only invocations proven to repeat the aggregate's same exact authority and outputs; retain the Spring example smoke, which is not the same consumer boundary. Reuse completed successful results for that same SHA rather than rerunning unchanged suites in parallel worktrees. Run post-publication consumer verification once the actual Central coordinates exist.
- **Remove no assurance gate:** current duplicate release/PR gates may be consolidated only after proving the replacement enforces the same evidence at the same commit and workflow boundary. Do not drop a gate to work around the current CI dependency failures.

## Owner decisions required

1. Identify the authoritative PARS specification/source, if this campaign label denotes an intended active workstream.
2. Approve the exact 0.7.0 release commit and a procedure for the now-dirty PR #633 without absorbing later master work.
3. Authorize creation of `v0.7.0` and remote publication after signed-bundle and candidate checks pass.
4. Decide the `tramai-platform` 0.7 idempotency boundary. The RC5 certificate leaves the project-to-deployment mapping unresolved; current project-key storage cannot substantiate deployment isolation. Ratify project-scoped behavior as a bounded weaker contract, or require trusted identity scoping / one-to-one binding before release.
5. Review the current PR #650 head and completed CI evidence before deciding whether to merge the documentation correction. Static-analysis failures match exact-master results; architecture and sovereign validation show dependency-resolution failures. No merge is performed by this report.

## Recommended next campaign

Complete the 0.7.0 release-candidate closeout on the approved immutable RC5 tree, including signing and clean Central consumer verification. Resolve #416 for the published platform scope through trusted identity scoping, a fail-closed project binding, or explicit owner acceptance of project-only semantics. After that, run the separately approved 0.8 governance/baseline migration work: resolve #524 attribution, build the integration-aware migration verifier (#510), and correct/re-measure global-state inventory without increasing deviation ceilings (#635). Keep PAC-5 outside that campaign until separately authorized. Resolve PARS source discovery before assigning its implementation work.
