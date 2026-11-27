package com.enterprise.legacy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class LegacyDiscoveryApplicationTest {
    @Test
    void contextLoads() {
        assertThat(LegacyDiscoveryApplication.class).isNotNull();
    }
}
