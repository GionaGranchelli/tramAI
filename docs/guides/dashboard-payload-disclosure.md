# Dashboard payload disclosure

Interaction payloads can contain confidential application data. Capture and
reading are opt-in. The default configuration does not expose a payload, even
when an operator can inspect governance.

To permit a scoped read, the host must enable the secured sovereign REST
control plane and `tramai.sovereign.ops.trace-payloads.enabled`, map a trusted
operator role to both `inspect-governance` and `inspect-payload`, and supply a
`TracePayloadDisclosurePolicy` bean. The policy receives the verified operator
and a capture-time scoped record and must return only the content that operator
is authorized to see, or null to deny. Policy implementations must not log raw
content. Built-in credential masking is supplementary and does not detect all
personal, customer or confidential data. Do not install an allow-all policy for
sensitive data.

A trusted capture integration must use `ScopedTracePayloadStore` to record the
payload with the full workload deployment identity and authoritative registration
version. Legacy unscoped `TracePayloadStore` records cannot be read from the
payload endpoint. A valid scoped timeline must contain the invocation and
attempt, and the registration must still match. The in-memory implementation is
for local, single-node use: its data is lost on restart and has no retention
limit. Hosts are responsible for capture, retention, access control and durable
storage appropriate to their deployment. No automatic production payload
capture is implied by installing the starter.

Runs Explorer uses bounded catalog queries. In-memory and JDBC stores implement
bounded paging. The file catalog scans at most 10,000 filesystem entries per
query and returns an unavailable response above that limit; use an indexed
catalog for larger datasets. A custom catalog without bounded paging is refused
rather than read in full. Pagination allows offsets up to 10,000; narrow the
search for larger result sets.
