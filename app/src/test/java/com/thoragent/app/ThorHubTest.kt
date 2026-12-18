package com.thoragent.app

import com.thoragent.app.core.provider.ModelCatalog
import com.thoragent.app.core.provider.ThorHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThorHubTest {
    @Test fun `preset ThorHub paling atas`() {
        val first = ModelCatalog.PRESETS.first()
        assertEquals("ThorHub", first.label)
        assertEquals("https://llm.thormarket.site/v1", first.baseUrl)
    }
    @Test fun `deteksi base url ThorHub`() {
        assertTrue(ThorHub.isThorHub("https://llm.thormarket.site/v1"))
        assertTrue(ThorHub.isThorHub("https://llm.thormarket.site/v1/"))
        assertFalse(ThorHub.isThorHub("https://openrouter.ai/api/v1"))
    }
    @Test fun `parse saldo dari payload data`() {
        val b = ThorHub.parseBalance(
            """{"data":{"token_limit":10000000,"tokens_used":150000,"tokens_remaining":9850000,"key_days_left":29,"is_active":true}}"""
        )!!
        assertEquals(9850000L, b.tokensRemaining)
        assertEquals(29L, b.keyDaysLeft)
        assertTrue(b.lines().any { it.contains("Sisa kuota") })
    }
    @Test fun `sisa dihitung bila tidak dikirim`() {
        val b = ThorHub.parseBalance("""{"token_limit":1000,"tokens_used":250}""")!!
        assertEquals(750L, b.tokensRemaining)
    }
    @Test fun `payload kosong null`() {
        assertNull(ThorHub.parseBalance("{}"))
        assertNull(ThorHub.parseBalance("bukan json"))
    }
}
