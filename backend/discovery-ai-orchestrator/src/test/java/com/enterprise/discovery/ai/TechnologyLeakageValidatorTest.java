package com.enterprise.discovery.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TechnologyLeakageValidatorTest {
    @Test
    void blocksAndSanitizesLegacyTechnologyTerms() {
        TechnologyLeakageValidator validator =
                new TechnologyLeakageValidator();
        String output = "The EJB DAO executes a PreparedStatement against DB2 "
                + "and ActionForm with WITH UR";

        var validation = validator.validate(output);

        assertFalse(validation.valid());
        assertTrue(validation.matches().contains("ejb"));
        assertTrue(validation.matches().contains("preparedstatement"));
        String sanitized = validator.sanitize(output);
        assertTrue(validator.validate(sanitized).valid());
        assertFalse(sanitized.toLowerCase().contains("preparedstatement"));
    }
}
