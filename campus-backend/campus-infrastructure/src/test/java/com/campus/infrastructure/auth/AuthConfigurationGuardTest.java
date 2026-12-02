package com.campus.infrastructure.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class AuthConfigurationGuardTest {
    @Test void demoRequiresExplicitDevelopmentProfile() {
        var env = new MockEnvironment().withProperty("campus.auth.demo-login-enabled", "true");
        assertThrows(IllegalStateException.class, () -> new AuthConfigurationGuard(env));
        env.setActiveProfiles("local");
        assertDoesNotThrow(() -> new AuthConfigurationGuard(env));
    }
    @Test void productionRejectsDemoAndHeader() {
        var env = new MockEnvironment(); env.setActiveProfiles("prod", "local");
        assertDoesNotThrow(() -> new AuthConfigurationGuard(env));
        env.withProperty("campus.auth.oidc.enabled", "true").withProperty("campus.auth.demo-login-enabled", "true");
        assertThrows(IllegalStateException.class, () -> new AuthConfigurationGuard(env));
        env.withProperty("campus.auth.demo-login-enabled", "false").withProperty("campus.auth.allow-header-identity", "true");
        assertThrows(IllegalStateException.class, () -> new AuthConfigurationGuard(env));
    }
    @Test void productionRejectsMissingSecret() {
        var env = new MockEnvironment().withProperty("campus.auth.oidc.enabled", "true")
                .withProperty("campus.auth.mode", "jwt").withProperty("campus.auth.jwt-secret", "");
        env.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class, () -> new AuthConfigurationGuard(env));
        env.withProperty("campus.auth.jwt-secret", java.util.UUID.randomUUID().toString());
        assertDoesNotThrow(() -> new AuthConfigurationGuard(env));
    }
}
