package dev.tramai.policy.validation;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Proves Java code in the implementation package still has no source-visible constructor path. */
class ValidatedPolicyConstructionBoundaryTest {

    @Test
    void samePackageJavaCannotUseTheValidatorOnlyCreationBridge() {
        assertTrue(Arrays.stream(ValidatedPolicy.class.getDeclaredConstructors())
                .filter(constructor -> Modifier.isPublic(constructor.getModifiers()))
                .allMatch(java.lang.reflect.Constructor::isSynthetic));

        Object companion = ValidatedPolicy.Companion;
        assertTrue(Arrays.stream(companion.getClass().getDeclaredMethods())
                .filter(method -> method.getName().startsWith("fromValidation"))
                .allMatch(java.lang.reflect.Method::isSynthetic));
    }
}
