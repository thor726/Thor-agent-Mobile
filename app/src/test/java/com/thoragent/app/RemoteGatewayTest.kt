package com.thoragent.app

import com.thoragent.app.core.remote.Pairing
import com.thoragent.app.core.remote.RemoteGateway
import com.thoragent.app.ui.remote.RemoteViewModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteGatewayTest {

    @Test
    fun pairingDariKodeQr() {
        val pairing = Pairing.parse("thor://pair?url=http%3A%2F%2F192.168.1.10%3A9120&token=abc")
        assertEquals("http://192.168.1.10:9120", pairing?.baseUrl)
        assertEquals("abc", pairing?.token)
    }

    @Test
    fun pairingDariJsonDanAlamatPolos() {
        val json = Pairing.parse("""{"url":"100.86.52.35","token":"xyz"}""")
        assertEquals("http://100.86.52.35:9120", json?.baseUrl)
        assertEquals("xyz", json?.token)
        val plain = Pairing.parse("dell.local", "tok")
        assertEquals("http://dell.local:9120", plain?.baseUrl)
        assertEquals("tok", plain?.token)
        assertNull(Pairing.parse("   "))
    }

    @Test
    fun extractTextDariKontenCampuran() {
        val element = Json.parseToJsonElement(
            """[{"type":"text","text":"halo "},{"type":"text","text":"dunia"}]"""
        )
        assertEquals("halo dunia", RemoteGateway.extractText(element))
    }

    @Test
    fun pilihanModelDariOpsiGateway() {
        val root = Json.parseToJsonElement(
            """{"providers":[{"provider":"thorhub","models":[{"id":"deepseek-v4-pro"}]}]}"""
        ).jsonObject
        val choices = RemoteViewModel.parseModelChoices(root)
        assertEquals(listOf("thorhub" to "deepseek-v4-pro"), choices)
    }
}
