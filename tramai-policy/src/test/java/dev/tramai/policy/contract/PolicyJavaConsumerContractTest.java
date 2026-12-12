package dev.tramai.policy.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tramai.policy.expression.Literal;
import dev.tramai.policy.expression.PolicyExpression;
import dev.tramai.policy.facts.PolicyFactValue;
import dev.tramai.policy.identity.ArtifactDigest;
import dev.tramai.policy.identity.BoundaryId;
import dev.tramai.policy.identity.CapabilityId;
import dev.tramai.policy.identity.CapabilityRef;
import dev.tramai.policy.identity.FactId;
import dev.tramai.policy.identity.FactSourceId;
import dev.tramai.policy.identity.ObligationId;
import dev.tramai.policy.model.ObligationSpec;
import dev.tramai.policy.identity.ParameterId;
import dev.tramai.policy.model.PolicyDefinition;
import dev.tramai.policy.identity.PolicyId;
import dev.tramai.policy.identity.PolicyRevision;
import dev.tramai.policy.model.PolicyRule;
import dev.tramai.policy.identity.PolicySchemaIdentity;
import dev.tramai.policy.identity.PolicyScopeRef;
import dev.tramai.policy.model.RequireMinimization;
import dev.tramai.policy.identity.RuleId;
import dev.tramai.policy.identity.SchemaId;
import dev.tramai.policy.identity.SchemaRevision;
import dev.tramai.policy.identity.ScopeId;
import dev.tramai.policy.identity.ScopeNamespace;
import dev.tramai.policy.schema.BooleanPolicyType;
import dev.tramai.policy.schema.DecimalPolicyType;
import dev.tramai.policy.schema.EnumDescriptor;
import dev.tramai.policy.schema.FactTrustRequirements;
import dev.tramai.policy.schema.FreshnessRequirement;
import dev.tramai.policy.schema.IntegerPolicyType;
import dev.tramai.policy.schema.ObligationDescriptor;
import dev.tramai.policy.schema.ObligationParameterDescriptor;
import dev.tramai.policy.schema.PolicyFactDescriptor;
import dev.tramai.policy.schema.PolicySchema;
import dev.tramai.policy.schema.PolicySchemaContent;
import dev.tramai.policy.schema.StringPolicyType;
import dev.tramai.policy.schema.PolicyOperator;
import dev.tramai.policy.schema.factory.PolicySchemaFactory;
import dev.tramai.policy.validation.ValidatedPolicy;
import dev.tramai.policy.identity.EnumTypeId;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Collection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
                new Literal<Boolean>(Boolean.TRUE, BooleanPolicyType.BOOLEAN),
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
                () -> new Literal("true", BooleanPolicyType.BOOLEAN));
        assertTrue(policy.getRules().get(0).getCondition() instanceof Literal<?>);
    }

    @Test
    void numericLiteralsRejectMutableNumericSubclassesAndAcceptExactValues() {
        assertThrows(IllegalArgumentException.class,
                () -> new Literal<>(new MutableDecimal(), DecimalPolicyType.DECIMAL));
        assertThrows(IllegalArgumentException.class,
                () -> new Literal<>(new MutableInteger(), IntegerPolicyType.INTEGER));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyFactValue(DecimalPolicyType.DECIMAL, new MutableDecimal()));

        assertEquals(new BigDecimal("1.00"),
                new Literal<>(new BigDecimal("1.00"), DecimalPolicyType.DECIMAL).getValue());
        assertEquals(BigInteger.TEN,
                new Literal<>(BigInteger.TEN, IntegerPolicyType.INTEGER).getValue());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void javaRawGenericsCannotCreateNonBooleanRuleConditionsOrMalformedConstraints() {
        PolicyExpression rawStringCondition = new Literal<>("not boolean", StringPolicyType.STRING);
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyRule(new RuleId("rule"), new BoundaryId("provider-input"),
                        (PolicyExpression<Boolean>) rawStringCondition, Collections.emptyList()));

        Collection rawWrongConstraint = new ArrayList();
        rawWrongConstraint.add(new StringBuilder("mutable"));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyRule(new RuleId("rule"), new BoundaryId("provider-input"),
                        new Literal<>(Boolean.TRUE, BooleanPolicyType.BOOLEAN), rawWrongConstraint));

        Collection rawNullConstraint = Arrays.asList((Object) null);
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyRule(new RuleId("rule"), new BoundaryId("provider-input"),
                        new Literal<>(Boolean.TRUE, BooleanPolicyType.BOOLEAN), rawNullConstraint));

        Collection rawWrongRules = List.of(new StringBuilder("mutable-rule"));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyDefinition(new PolicyId("policy"),
                        new PolicyScopeRef(new ScopeNamespace("tenant"), new ScopeId("acme")),
                        new PolicyRevision("1"),
                        new PolicySchemaIdentity(new SchemaId("schema"), new SchemaRevision("1"),
                                new ArtifactDigest("sha256:" + "a".repeat(64))),
                        rawWrongRules));

        Collection rawWrongObligations = List.of(new StringBuilder("mutable-obligation"));
        assertThrows(IllegalArgumentException.class,
                () -> new RequireMinimization(rawWrongObligations));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void javaRawMapsCannotCreateMalformedObligationArguments() {
        Map rawWrongKey = new LinkedHashMap();
        rawWrongKey.put(new StringBuilder("mutable-key"),
                new Literal<>("value", StringPolicyType.STRING));
        assertThrows(IllegalArgumentException.class,
                () -> new ObligationSpec(new ObligationId("minimize"),
                        new CapabilityRef(new CapabilityId("redact")), rawWrongKey));

        Map rawWrongValue = new LinkedHashMap();
        rawWrongValue.put(new ParameterId("field"), new StringBuilder("mutable-value"));
        assertThrows(IllegalArgumentException.class,
                () -> new ObligationSpec(new ObligationId("minimize"),
                        new CapabilityRef(new CapabilityId("redact")), rawWrongValue));

        Map rawNullEntry = new LinkedHashMap();
        rawNullEntry.put(new ParameterId("field"), null);
        assertThrows(IllegalArgumentException.class,
                () -> new ObligationSpec(new ObligationId("minimize"),
                        new CapabilityRef(new CapabilityId("redact")), rawNullEntry));

        Map rawNullKey = new LinkedHashMap();
        rawNullKey.put(null, new Literal<>("value", StringPolicyType.STRING));
        assertThrows(IllegalArgumentException.class,
                () -> new ObligationSpec(new ObligationId("minimize"),
                        new CapabilityRef(new CapabilityId("redact")), rawNullKey));
    }

    @Test
    void mapEntryValuesAreCapturedOnceValidatedAndStored() {
        ParameterId acceptedKey = new ParameterId("field");
        PolicyExpression<?> acceptedValue = new Literal<>("value", StringPolicyType.STRING);
        Map<ParameterId, PolicyExpression<?>> adversarialMap = new SingleEntryMap(
                new ChangingEntry<>(acceptedKey, acceptedValue,
                        new StringBuilder("later-invalid-key"), new StringBuilder("later-invalid-value")));

        ObligationSpec obligation = new ObligationSpec(new ObligationId("minimize"),
                new CapabilityRef(new CapabilityId("redact")), adversarialMap);

        assertEquals(1, obligation.getArguments().size());
        assertTrue(obligation.getArguments().containsKey(acceptedKey));
        assertTrue(obligation.getArguments().get(acceptedKey) == acceptedValue);
        assertThrows(UnsupportedOperationException.class,
                () -> obligation.getArguments().clear());
    }

    private static final class SingleEntryMap<K, V> extends AbstractMap<K, V> {
        private final Map.Entry<K, V> entry;

        private SingleEntryMap(Map.Entry<K, V> entry) {
            this.entry = entry;
        }

        @Override
        public java.util.Set<Map.Entry<K, V>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<K, V>> iterator() {
                    return Collections.singleton(entry).iterator();
                }

                @Override
                public int size() {
                    return 1;
                }
            };
        }
    }

    private static final class ChangingEntry<K, V> extends AbstractMap.SimpleEntry<K, V> {
        private final Object laterKey;
        private final Object laterValue;
        private int keyReads;
        private int valueReads;

        private ChangingEntry(K key, V value, Object laterKey, Object laterValue) {
            super(key, value);
            this.laterKey = laterKey;
            this.laterValue = laterValue;
        }

        @Override
        @SuppressWarnings("unchecked")
        public K getKey() {
            return keyReads++ == 0 ? super.getKey() : (K) laterKey;
        }

        @Override
        @SuppressWarnings("unchecked")
        public V getValue() {
            return valueReads++ == 0 ? super.getValue() : (V) laterValue;
        }
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void javaRawCollectionsCannotInjectInvalidOrNullSchemaValues() {
        PolicySchemaIdentity identity = new PolicySchemaIdentity(
                new SchemaId("schema"), new SchemaRevision("1"),
                new ArtifactDigest("sha256:" + "a".repeat(64)));

        Collection rawMutableBoundary = List.of(new StringBuilder("mutable-boundary"));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicySchema(identity,
                        new PolicySchemaContent(rawMutableBoundary,
                                Collections.emptyList(), Collections.emptyList(), Collections.emptyList())));

        Collection rawNullBoundary = Arrays.asList((Object) null);
        assertThrows(IllegalArgumentException.class,
                () -> new PolicySchema(identity,
                        new PolicySchemaContent(rawNullBoundary,
                                Collections.emptyList(), Collections.emptyList(), Collections.emptyList())));

        Collection rawInvalidFact = List.of(new StringBuilder("mutable-fact"));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicySchema(identity,
                        new PolicySchemaContent(List.of(new BoundaryId("provider-input")),
                                rawInvalidFact, Collections.emptyList(), Collections.emptyList())));

        Collection rawNullFact = Arrays.asList((Object) null);
        assertThrows(IllegalArgumentException.class,
                () -> new PolicySchema(identity,
                        new PolicySchemaContent(List.of(new BoundaryId("provider-input")),
                                rawNullFact, Collections.emptyList(), Collections.emptyList())));

        Collection rawInvalidEnumMember = List.of(new StringBuilder("mutable-enum-value"));
        assertThrows(IllegalArgumentException.class,
                () -> new EnumDescriptor(new EnumTypeId("classification"), rawInvalidEnumMember));

        Collection rawInvalidObligation = List.of(new StringBuilder("mutable-obligation"));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicySchema(identity,
                        new PolicySchemaContent(List.of(new BoundaryId("provider-input")),
                                Collections.emptyList(), Collections.emptyList(), rawInvalidObligation)));

        Collection rawInvalidFactSources = List.of(new StringBuilder("mutable-source"));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyFactDescriptor<>(new FactId("data.text"), StringPolicyType.STRING,
                        new FactTrustRequirements(rawInvalidFactSources, false, FreshnessRequirement.None.INSTANCE),
                        List.of(new BoundaryId("provider-input")), List.of(PolicyOperator.EQUAL)));

        Collection rawInvalidObligationParameters = List.of(new StringBuilder("mutable-parameter"));
        assertThrows(IllegalArgumentException.class,
                () -> new ObligationDescriptor(new ObligationId("redact"),
                        new CapabilityRef(new CapabilityId("redact")),
                        List.of(new BoundaryId("provider-input")), rawInvalidObligationParameters));
    }

    @Test
    void identifiersRejectC0AndC1IsoControlCharacters() {
        assertThrows(IllegalArgumentException.class, () -> new PolicyId("bad\u0000value"));
        assertThrows(IllegalArgumentException.class, () -> new PolicyId("bad\u001fvalue"));
        assertThrows(IllegalArgumentException.class, () -> new PolicyId("bad\u0085value"));
        assertThrows(IllegalArgumentException.class, () -> new PolicyId("bad\u009fvalue"));
    }

    @Test
    void validatedPolicyHasNoPublicConstructionPath() {
        assertTrue(java.util.Arrays.stream(ValidatedPolicy.class.getConstructors())
                .allMatch(java.lang.reflect.Constructor::isSynthetic));
        assertTrue(java.util.Arrays.stream(ValidatedPolicy.class.getDeclaredConstructors())
                .anyMatch(constructor -> java.lang.reflect.Modifier.isPrivate(constructor.getModifiers())));
        assertTrue(java.util.Arrays.stream(ValidatedPolicy.Companion.getClass().getDeclaredMethods())
                .filter(method -> method.getName().startsWith("fromValidation"))
                .allMatch(java.lang.reflect.Method::isSynthetic));
    }

    @Test
    void javaHostCanCreateSchemaWithCanonicalContentIdentity() {
        PolicySchema schema = PolicySchemaFactory.create(
                new SchemaId("schema"), new SchemaRevision("v1"),
                new PolicySchemaContent(List.of(new BoundaryId("provider-input")),
                        Collections.emptyList(), Collections.emptyList(), Collections.emptyList()));

        assertTrue(schema.getIdentity().getContentDigest().getValue().matches("sha256:[0-9a-f]{64}"));
    }

    private static final class MutableDecimal extends BigDecimal {
        private int comparisonResult = -1;

        private MutableDecimal() {
            super("100");
        }

        @Override
        public int compareTo(BigDecimal other) {
            return comparisonResult;
        }
    }

    private static final class MutableInteger extends BigInteger {
        private int comparisonResult = -1;

        private MutableInteger() {
            super("100");
        }

        @Override
        public int compareTo(BigInteger other) {
            return comparisonResult;
        }
    }
}
