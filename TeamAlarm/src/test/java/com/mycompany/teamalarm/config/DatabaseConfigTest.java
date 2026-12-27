package com.mycompany.teamalarm.config;

import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseConfigTest {

    @Test
    void parsesCloudDatabaseUrlWithPercentEncodedCredentialsAndDefaultsSslRequire() {
        Properties props = new Properties();
        Map<String, String> env = Map.of(
                "DATABASE_URL", "postgres://u%2B1:p%40ss%231@db.render.com:5432/prod_db"
        );

        DatabaseConfig cfg = DatabaseConfig.fromSources(props, env);

        assertEquals("db.render.com", cfg.getHost());
        assertEquals(5432, cfg.getPort());
        assertEquals("prod_db", cfg.getDatabaseName());
        assertEquals("u+1", cfg.getUsername());
        assertEquals("p@ss#1", cfg.getPassword());
        assertEquals("require", cfg.getSslMode());
        assertEquals("jdbc:postgresql://db.render.com:5432/prod_db?sslmode=require", cfg.getJdbcUrl());
    }

    @Test
    void parsesLocalDatabaseUrlWithDefaultSslPrefer() {
        Properties props = new Properties();
        Map<String, String> env = Map.of(
                "DATABASE_URL", "postgresql://teamalarm:123456@localhost:5432/group_scheduler_db"
        );

        DatabaseConfig cfg = DatabaseConfig.fromSources(props, env);

        assertEquals("localhost", cfg.getHost());
        assertEquals(5432, cfg.getPort());
        assertEquals("group_scheduler_db", cfg.getDatabaseName());
        assertEquals("teamalarm", cfg.getUsername());
        assertEquals("123456", cfg.getPassword());
        assertEquals("prefer", cfg.getSslMode());
    }

    @Test
    void prefersPortEnvOverServerPortAndDefault8080() {
        Properties props = new Properties();
        DatabaseConfig defaultCfg = DatabaseConfig.fromSources(props, Map.of());
        assertEquals(8080, defaultCfg.getServerPort());

        DatabaseConfig serverPortCfg = DatabaseConfig.fromSources(props, Map.of("SERVER_PORT", "7070"));
        assertEquals(7070, serverPortCfg.getServerPort());

        DatabaseConfig portCfg = DatabaseConfig.fromSources(props, Map.of("PORT", "9090", "SERVER_PORT", "7070"));
        assertEquals(9090, portCfg.getServerPort());
    }

    @Test
    void productionRejectsDefaultOrShortTokenSecret() {
        Properties props = new Properties();
        DatabaseConfig defaultSecretCfg = DatabaseConfig.fromSources(props, Map.of(
                "APP_ENV", "production",
                "AUTH_TOKEN_SECRET", DatabaseConfig.DEFAULT_DEV_SECRET
        ));
        assertTrue(defaultSecretCfg.isProduction());
        assertThrows(IllegalStateException.class, () -> defaultSecretCfg.validateForStartup(false));

        DatabaseConfig shortSecretCfg = DatabaseConfig.fromSources(props, Map.of(
                "APP_ENV", "production",
                "AUTH_TOKEN_SECRET", "too-short-secret-123"
        ));
        assertThrows(IllegalStateException.class, () -> shortSecretCfg.validateForStartup(false));
    }

    @Test
    void productionRejectsSeedDemoFlag() {
        String strongSecret = "a-very-strong-production-secret-key-2026-xyz";
        DatabaseConfig cfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "APP_ENV", "production",
                "AUTH_TOKEN_SECRET", strongSecret
        ));
        assertThrows(IllegalStateException.class, () -> cfg.validateForStartup(true));

        DatabaseConfig envSeedCfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "APP_ENV", "production",
                "AUTH_TOKEN_SECRET", strongSecret,
                "DB_SEED_DEMO", "true"
        ));
        assertThrows(IllegalStateException.class, () -> envSeedCfg.validateForStartup(false));
    }

    @Test
    void productionPassesWithStrongSecretAndNoSeed() {
        String strongSecret = "a-very-strong-production-secret-key-2026-xyz";
        DatabaseConfig cfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "APP_ENV", "production",
                "AUTH_TOKEN_SECRET", strongSecret,
                "ALLOWED_ORIGINS", "https://teamalarm.app, https://www.teamalarm.app",
                "ADMIN_USERNAME", "rootadmin",
                "ADMIN_EMAIL", "admin@teamalarm.app",
                "ADMIN_PASSWORD", "Str0ngPass!"
        ));
        assertDoesNotThrow(() -> cfg.validateForStartup(false));
        assertTrue(cfg.isTrustProxy());
        assertFalse(cfg.isSeedDemo());
        assertEquals(2, cfg.getAllowedOrigins().size());
        assertEquals("https://teamalarm.app", cfg.getAllowedOrigins().get(0));
        assertEquals("https://www.teamalarm.app", cfg.getAllowedOrigins().get(1));
        assertEquals("rootadmin", cfg.getAdminUsername());
        assertEquals("admin@teamalarm.app", cfg.getAdminEmail());
        assertEquals("Str0ngPass!", cfg.getAdminPassword());
    }

    @Test
    void aiConfigDefaultsToDisabledAndClampsTimeoutAndRateLimit() {
        DatabaseConfig defaultCfg = DatabaseConfig.fromSources(new Properties(), Map.of());
        assertFalse(defaultCfg.isAiEnabled());
        assertEquals("gemini-2.5-flash", defaultCfg.getGeminiModel());
        assertEquals("https://generativelanguage.googleapis.com", defaultCfg.getGeminiApiBaseUrl());
        assertEquals(15, defaultCfg.getAiTimeoutSeconds());
        assertEquals(15, defaultCfg.getAiRateLimitPerMinute());

        DatabaseConfig enabledCfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "GEMINI_API_KEY", "test-key-123",
                "GEMINI_MODEL", "gemini-2.5-pro",
                "AI_TIMEOUT_SECONDS", "120",
                "AI_RATE_LIMIT_PER_MINUTE", "0"
        ));
        assertTrue(enabledCfg.isAiEnabled());
        assertEquals("gemini-2.5-pro", enabledCfg.getGeminiModel());
        assertEquals(60, enabledCfg.getAiTimeoutSeconds());
        assertEquals(1, enabledCfg.getAiRateLimitPerMinute());

        DatabaseConfig lowTimeoutCfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "AI_TIMEOUT_SECONDS", "1"
        ));
        assertEquals(3, lowTimeoutCfg.getAiTimeoutSeconds());
    }
}
