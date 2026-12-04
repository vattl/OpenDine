package com.lanf.saas.billing;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SaasBillingMigrationTest {
    static final String MIGRATION = "db/migration/V098__saas_billing.sql";

    @Test
    void paidOrdersAndEntitlementsHaveVersionedPersistence() {
        assertTrue(new ClassPathResource(MIGRATION).exists(), "Versioned SaaS billing migration must exist");
    }
}
