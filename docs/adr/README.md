# Architecture Decision Records

This directory records the key architectural decisions currently implied by the design and roadmap.

## ADR Index

- [ADR-001: Use Annotated Interface Methods as the Primary AI Abstraction](./adr-001.md)
- [ADR-002: Start with Runtime Proxy Generation Using JDK Dynamic Proxy](./adr-002.md)
- [ADR-003: Make Structured Output the Default Non-String Contract](./adr-003.md)
- [ADR-004: Use Custom Jackson-Based Schema Generation](./adr-004.md)
- [ADR-005: Keep the Core Framework-Agnostic and Ship Adapters Separately](./adr-005.md)
- [ADR-006: Enable OpenTelemetry Observability Automatically When Present](./adr-006.md)
- [ADR-007: Resolve Providers from Model Names with Explicit Override Support](./adr-007.md)
- [ADR-008: Build Kotlin-Native APIs with Java-Friendly Entry Points](./adr-008.md)
- [ADR-009: Keep Retry Orchestration in tramai-engine and Structured Analysis in tramai-structured](./adr-009.md)
- [ADR-010: Use an Explicit Provider Registry Instead of Model-Prefix Routing](./adr-010.md)
- [ADR-011: Support Explicit Blocking Service Interfaces in v1 Instead of Auto-Generated `*Blocking` Counterparts](./adr-011.md)
- [ADR-012: Keep `tramai-standalone` Minimal and Make Observability an Explicit Opt-In Module](./adr-012.md)
- [ADR-013: Start Streaming with Raw Text and a Dedicated Streaming Contract](./adr-013.md)
- [ADR-014: Keep Tool Calling Engine-Owned and Provider-Portable](./adr-014.md)
- [ADR-015: Limit Streaming Failover to Startup Before the First Emitted Token](./adr-015.md)
- [ADR-016: Keep Runtime Proxies and Ship Explicit Native-Image Proxy Metadata Support](./adr-016.md)
- [ADR-017: Keep Orchestration Typed, Workflow-Owned, and Optional Above `tramai-engine`](./adr-017.md)
- [ADR-018: Separate Security Enforcement from SaaS Platform Concerns](./adr-018.md)
- [ADR-019: Reason Over the Authoritative Governance Decision Type](./adr-019.md)
- [ADR-020: Stage Governance Vocabulary Before Its Producer](./adr-020.md)
- [ADR-021: Supported Headless Workflow Cancellation Control Boundary & Transactional Evidence Coupling](./adr-021.md)
- [ADR-022: Keep Policy-as-Code Declarative and Constraint-Producing](./adr-022-policy-as-code-constraint-library.md)

## ADR Conventions

- Status values: `proposed`, `accepted`, `superseded`, `deprecated`
- ADRs should describe one decision each
- Follow-up ADRs should supersede older ones instead of rewriting history
- Decisions that are still open in `DESIGN.md` can be captured later as separate proposed ADRs if they become active design work

- [ADR-023: Optional workflow execution relationship evidence](./adr-023.md)
- [ADR-024: Scoped payload disclosure](./adr-024.md)
