package dev.tramai.policy.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tramai.policy.expression.Literal;
import dev.tramai.policy.model.ArtifactDigest;
import dev.tramai.policy.model.BoundaryId;
import dev.tramai.policy.model.PolicyDefinition;
import dev.tramai.policy.model.PolicyId;
import dev.tramai.policy.model.PolicyRevision;
import dev.tramai.policy.model.PolicyRule;
import dev.tramai.policy.model.PolicySchemaIdentity;
import dev.tramai.policy.model.PolicyScopeRef;
import dev.tramai.policy.model.RuleId;
import dev.tramai.policy.model.SchemaId;
import dev.tramai.policy.model.SchemaRevision;
import dev.tramai.policy.model.ScopeId;
import dev.tramai.policy.model.ScopeNamespace;
import dev.tramai.policy.schema.BooleanPolicyType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Compiles and exercises the preview model using ordinary Java source. */
class PolicyJavaConsumerContractTest {

    @Test
    void javaCanConstructAndReadPolicyModel() {
        PolicySchemaIdentity schema = new PolicySchemaIdentity(
                new SchemaId("schema"),
                new SchemaRevision("1"),
                new ArtifactDigest("sha256:" + "a".repeat(64)));
        PolicyRule rule = new PolicyRule(
                new RuleId("rule"),
                new BoundaryId("provider-input"),
                new Literal<Boolean>(Boolean.TRUE, BooleanPolicyType.INSTANCE),
                Collections.emptyList());
        List<PolicyRule> sourceRules = new ArrayList<>();
        sourceRules.add(rule);
        PolicyDefinition policy = new PolicyDefinition(
                new PolicyId("policy"),
                new PolicyScopeRef(new ScopeNamespace("tenant"), new ScopeId("acme")),
                new PolicyRevision("1"),
                schema,
                sourceRules);

        sourceRules.clear();

        assertEquals("policy", policy.getId().getValue());
        assertEquals("schema", policy.getSchemaIdentity().getId().getValue());
        assertEquals(1, policy.getRules().size());
        assertEquals("provider-input", policy.getRules().get(0).getBoundary().getValue());
        assertThrows(UnsupportedOperationException.class, () -> policy.getRules().clear());
        assertThrows(IllegalArgumentException.class, () -> new PolicyId(" "));
        assertThrows(IllegalArgumentException.class,
                () -> new Literal("true", BooleanPolicyType.INSTANCE));
        assertTrue(policy.getRules().get(0).getCondition() instanceof Literal<?>);
    }
}
