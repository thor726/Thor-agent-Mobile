package com.thoragent.app

import com.thoragent.app.core.diag.FriendlyError
import com.thoragent.app.core.provider.ProviderNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class FriendlyErrorTest {

    @Test fun `pesan kriptik ter-obfuscate tidak bocor ke pengguna`() {
        // Bug lapangan: toast "kesalahan: i3.d"
        assertTrue(FriendlyError.isCryptic("i3.d"))
        val msg = FriendlyError.message(RuntimeException("i3.d"), "Tool terminal")
        assertFalse(msg.contains("i3.d"))
        assertTrue(msg.contains("Tool terminal"))
    }

    @Test fun `pesan manusia diteruskan`() {
        assertFalse(FriendlyError.isCryptic("model tidak ditemukan di provider ini"))
        val msg = FriendlyError.message(
            RuntimeException("model tidak ditemukan di provider ini"), "Chat"
        )
        assertTrue(msg.contains("model tidak ditemukan"))
    }

    @Test fun `timeout dan host tidak ditemukan dijelaskan`() {
        assertTrue(
            FriendlyError.message(SocketTimeoutException(), "Chat")
                .contains("kehabisan waktu")
        )
        assertTrue(
            FriendlyError.message(UnknownHostException("x"), "Chat")
                .contains("tidak ditemukan")
        )
    }

    @Test fun `nama custom provider otomatis dari host`() {
        assertEquals("Lokal (localhost:11434)", ProviderNames.autoName("http://localhost:11434/v1"))
        assertEquals("RunPod (xyz.runpod.io)", ProviderNames.autoName("https://xyz.runpod.io/v1"))
        assertEquals("Openrouter.ai", ProviderNames.autoName("https://openrouter.ai/api/v1"))
        assertEquals("Custom provider", ProviderNames.autoName(""))
        assertEquals("llm.thormarket.site/v1", ProviderNames.shortUrl("https://llm.thormarket.site/v1"))
    }
}
