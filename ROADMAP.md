# TramAI Roadmap

> **Current published release:** [TramAI 0.7.0 — Governed AI Control Plane](docs/releases/0.7.0-release-notes.md) (`v0.7.0`)
> **Active incremental release:** [TramAI 0.7.1 — Release Continuity & Policy as Code Preview](docs/roadmap/releases/0.7.1/RELEASE-SCOPE.md) ([Execution Board](docs/roadmap/releases/0.7.1/EXECUTION-BOARD.md))
> **Programme roadmap (`0.7.1`–`0.7.7` → `0.8.0`):** [TramAI 0.8.0 — Governance DX & Intelligence](docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md)
> **Cross-release product strategy:** [TramAI 0.7.0 → 0.11.0](docs/LONG-TERM-ROADMAP-0.7-0.11.md)
> **Versioning & compatibility policy:** [Incremental Release & Compatibility Policy](docs/reference/release-compatibility-policy.md)

TramAI's roadmap authority is intentionally split by purpose:

1. **Root roadmap (`ROADMAP.md`)** — top-level navigation and release overview.
2. **Long-term roadmap ([`docs/LONG-TERM-ROADMAP-0.7-0.11.md`](docs/LONG-TERM-ROADMAP-0.7-0.11.md))** — cross-release product strategy (`0.7.0` → `0.11.0`).
3. **Programme & release roadmaps (`docs/ROADMAP-*.md`)** — authoritative outcomes, incremental sequence, and scope per major milestone.
4. **Version-specific release scopes & execution boards (`docs/roadmap/releases/<version>/`)** — active release boundaries, acceptance criteria, and `R*` tasks (starting with [`0.7.1`](docs/roadmap/releases/0.7.1/EXECUTION-BOARD.md)).
5. **Compatibility policy ([`docs/reference/release-compatibility-policy.md`](docs/reference/release-compatibility-policy.md))** — pre-`1.0` versioning, consumer guarantees, and release lifecycle.
6. **ADRs ([`docs/adr/README.md`](docs/adr/README.md))** and **release evidence ([`docs/releases/`](docs/releases/))** — accepted architectural decisions and immutable historical qualification records.
7. **Design notes ([`docs/design/`](docs/design/))** — supporting architecture explorations; design notes do not expand release scope unless adopted by the authoritative roadmap.

## Release sequence

| Release | Theme | Status | Authoritative document |
|---|---|---|---|
| **0.7.0** | Governed AI Control Plane | Published (`v0.7.0`) | [`docs/ROADMAP-0.7.0-RELEASE-CUT.md`](docs/ROADMAP-0.7.0-RELEASE-CUT.md) · [Release Notes](docs/releases/0.7.0-release-notes.md) |
| **0.7.1** | Release Continuity & Policy as Code Preview | Active (`0.7.1-SNAPSHOT`) | [`docs/roadmap/releases/0.7.1/RELEASE-SCOPE.md`](docs/roadmap/releases/0.7.1/RELEASE-SCOPE.md) · [Board](docs/roadmap/releases/0.7.1/EXECUTION-BOARD.md) |
| **0.7.2 – 0.7.7** | Incremental Governance DX Releases | Planned baseline | [`docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md) |
| **0.8.0** | Governance DX & Intelligence (Integration & Qualification) | Planned target | [`docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md) |
| **0.9.0** | Enterprise Deployment & Security | Candidate | [`docs/ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md`](docs/ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md) |
| **0.10.0** | Governed Learning & Optimization | Candidate | [`docs/ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md`](docs/ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md) |
| **0.11.0** | Durable Workflow Composition | Candidate | [`docs/ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md`](docs/ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md) |

> **Historical epic disambiguation:** Internal sub-epics `0.7.1`–`0.7.8` under [`docs/roadmap/0.7.0/`](docs/roadmap/0.7.0/README.md) were historical workstreams delivered inside published release `0.7.0`. They are distinct from the incremental `0.7.1`–`0.7.7` Maven releases tracked under `docs/roadmap/releases/` with `R071-*`–`R080-*` task identifiers.

## Historical roadmaps

Historical roadmap documents remain available for context and link compatibility, but they no longer define current release ownership:

- [`docs/archive/ROADMAP-0.6.0.md`](docs/archive/ROADMAP-0.6.0.md) — completed 0.6.0 quality/architecture roadmap.
- [`docs/POST-SOVEREIGNTY-ROADMAP.md`](docs/POST-SOVEREIGNTY-ROADMAP.md) — post-sovereignty planning that preceded the normalized 0.7–0.11 sequence.
- [`docs/historical/SOVEREIGN-AGENT-RUNTIME-ROADMAP.md`](docs/historical/SOVEREIGN-AGENT-RUNTIME-ROADMAP.md) — the previous root sovereign-agent roadmap retained verbatim.

For current implementation maturity rather than future scope, see [`docs/STATUS.md`](docs/STATUS.md).
