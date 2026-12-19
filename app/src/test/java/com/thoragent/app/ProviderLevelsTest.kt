package com.thoragent.app

import com.thoragent.app.core.provider.ProviderLevel
import com.thoragent.app.core.provider.ProviderLevels
import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderLevelsTest {
    @Test fun `default medium aman`() {
        assertEquals(ProviderLevel.MEDIUM, ProviderLevels.DEFAULT)
        assertEquals(0.7, ProviderLevels.temperature(ProviderLevels.DEFAULT), 0.0)
        assertEquals(8192, ProviderLevels.maxTokens(ProviderLevels.DEFAULT))
    }

    @Test fun `level kreativitas dipetakan bolak balik`() {
        ProviderLevel.entries.forEach { level ->
            assertEquals(level, ProviderLevels.temperatureLevel(ProviderLevels.temperature(level)))
        }
    }

    @Test fun `level panjang balasan dipetakan bolak balik`() {
        ProviderLevel.entries.forEach { level ->
            assertEquals(level, ProviderLevels.maxTokensLevel(ProviderLevels.maxTokens(level)))
        }
    }

    @Test fun `nilai ekstrem lama dinormalkan ke high aman`() {
        assertEquals(ProviderLevel.HIGH, ProviderLevels.temperatureLevel(2.0))
        assertEquals(1.0, ProviderLevels.normalizedTemperature(2.0), 0.0)
        assertEquals(ProviderLevel.HIGH, ProviderLevels.maxTokensLevel(32768))
        assertEquals(16384, ProviderLevels.normalizedMaxTokens(32768))
    }

    @Test fun `nilai lama terdekat tidak berubah level`() {
        assertEquals(ProviderLevel.LOW, ProviderLevels.temperatureLevel(0.2))
        assertEquals(ProviderLevel.MEDIUM, ProviderLevels.temperatureLevel(0.7))
        assertEquals(ProviderLevel.LOW, ProviderLevels.maxTokensLevel(4096))
        assertEquals(ProviderLevel.MEDIUM, ProviderLevels.maxTokensLevel(8192))
    }
}
