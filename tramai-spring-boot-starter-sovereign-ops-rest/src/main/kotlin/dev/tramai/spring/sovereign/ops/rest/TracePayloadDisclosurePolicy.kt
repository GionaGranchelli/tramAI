package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.core.observation.attempt.AttemptPayloadRecord
import dev.tramai.core.observation.attempt.ScopedAttemptPayloadRecord
import dev.tramai.core.operator.OperatorPrincipal

/**
 * Application-owned disclosure decision for sensitive model interaction content.
 * Return null to deny; otherwise return only content explicitly authorized for the
 * verified operator and bound scope. The returned identities must match the input.
 * Implementations must not log raw content. No policy means no disclosure.
 */
public fun interface TracePayloadDisclosurePolicy {
    public fun disclose(
        operator: OperatorPrincipal,
        record: ScopedAttemptPayloadRecord,
    ): AttemptPayloadRecord?
}
