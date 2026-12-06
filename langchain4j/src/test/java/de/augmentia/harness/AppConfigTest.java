package de.augmentia.harness;

import de.augmentia.harness.config.AppConfig;
import de.augmentia.harness.core.PermissionGate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppConfigTest {

    @Test
    void loadReadsClasspathProperties() {
        AppConfig config = AppConfig.load();
        assertTrue(config.port() > 0);
        assertNotNull(config.provider());
        assertNotNull(config.modelName());
        assertEquals(PermissionGate.Mode.DEFAULT, config.permissionGateMode());
    }

    @Test
    void invalidPermissionModeFallsBackToDefault() {
        AppConfig config = new AppConfig(
                18000, "workspace", "fake", "", "gpt-4o-mini", "https://api.openai.com/v1",
                25, 1.0, 50_000, 0, 3, 1_000,
                "not-a-mode", 60_000L, "harness.db", "", "LOCAL");
        assertEquals(PermissionGate.Mode.DEFAULT, config.permissionGateMode());
    }

    @Test
    void recordAccessorsExposeValues() {
        AppConfig config = new AppConfig(
                18001, "workspace", "openai", "key", "model", "url",
                10, 2.0, 1000, 500, 4, 100,
                "YOLO", 60_000L, "db", "endpoint", "VERIFIED");
        assertEquals(18001, config.port());
        assertEquals("workspace", config.workspace());
        assertEquals("openai", config.provider());
        assertEquals("key", config.apiKey());
        assertEquals("model", config.modelName());
        assertEquals("url", config.baseUrl());
        assertEquals(10, config.maxTurns());
        assertEquals(2.0, config.maxCost());
        assertEquals(1000, config.compactAtTokens());
        assertEquals(500, config.wallClockMaxMs());
        assertEquals(4, config.maxRetries());
        assertEquals(100, config.retryBackoffMs());
        assertEquals(PermissionGate.Mode.YOLO, config.permissionGateMode());
        assertEquals(60_000L, config.approvalTimeoutMs());
        assertEquals("db", config.dbPath());
        assertEquals("endpoint", config.mcpEndpoint());
        assertEquals("VERIFIED", config.mcpTrustTier());
    }
}
