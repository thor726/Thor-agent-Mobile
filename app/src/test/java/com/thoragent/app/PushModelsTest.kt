package com.thoragent.app

import com.thoragent.app.core.push.PushPayload
import com.thoragent.app.core.push.PushPrefs
import com.thoragent.app.core.push.PushProtocol
import com.thoragent.app.core.push.PushStatus
import com.thoragent.app.core.push.pushPairPayload
import com.thoragent.app.core.push.pushPrefsPayload
import com.thoragent.app.core.remote.Pairing
import com.thoragent.app.core.remote.RemoteGateway
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushModelsTest {

    @Test
    fun payloadFcmHanyaKindDanSession() {
        val payload = PushPayload.parse(
            mapOf("kind" to "message", "session_id" to "sesi-123", "text" to "rahasia")
        )
        assertEquals("message", payload.kind)
        assertEquals("sesi-123", payload.sessionId)
        // Notifikasi generik: isi pesan tidak pernah ikut tampil.
        assertEquals("Thor — ada pesan baru.", payload.notificationText)
        assertFalse(payload.notificationText.contains("rahasia"))
    }

    @Test
    fun payloadKindLainDanKosong() {
        assertEquals(
            "Notifikasi tes Thor sampai di HP ini.",
            PushPayload.parse(mapOf("kind" to "test")).notificationText
        )
        assertEquals(
            "Thor — tugas terjadwal selesai.",
            PushPayload.parse(mapOf("kind" to "cron", "session_id" to "x")).notificationText
        )
        // Kind tak dikenal / data kosong -> pesan generik, bukan crash.
        assertEquals("message", PushPayload.parse(mapOf("kind" to "aneh")).kind)
        assertEquals("", PushPayload.parse(emptyMap()).sessionId)
    }

    @Test
    fun prefsRoundTripDanDefault() {
        val prefs = PushPrefs(message = true, cron = false)
        assertEquals(prefs, PushPrefs.fromJson(prefs.toJson()))
        assertEquals(PushPrefs(true, true), PushPrefs.fromJson(null))
        val partial = Json.parseToJsonElement("""{"cron":false}""").jsonObject
        assertEquals(PushPrefs(message = true, cron = false), PushPrefs.fromJson(partial))
    }

    @Test
    fun relayUrlDefaultDanNormalisasi() {
        assertEquals(
            "https://relay.thoragent.web.id",
            PushProtocol.normalizeRelayUrl(null)
        )
        assertEquals(
            "https://relay.thoragent.web.id",
            PushProtocol.normalizeRelayUrl("  ")
        )
        assertEquals(
            "https://relay.contoh.id",
            PushProtocol.normalizeRelayUrl("relay.contoh.id/")
        )
        assertEquals(
            "http://192.168.1.5:8080",
            PushProtocol.normalizeRelayUrl("http://192.168.1.5:8080/")
        )
    }

    @Test
    fun payloadPairingDanPrefsSesuaiProtokol() {
        val pair = pushPairPayload(
            fcmToken = "token-fcm",
            relayUrl = "relay.thoragent.web.id",
            deviceName = "Google Pixel 8",
            prefs = PushPrefs(message = true, cron = false)
        )
        assertEquals(
            """{"fcm_token":"token-fcm","relay_url":"https://relay.thoragent.web.id",""" +
                """"device_name":"Google Pixel 8","prefs":{"message":true,"cron":false}}""",
            pair.toString()
        )
        assertEquals(
            """{"prefs":{"message":false,"cron":true}}""",
            pushPrefsPayload(PushPrefs(message = false, cron = true)).toString()
        )
    }

    @Test
    fun statusGatewayTerbacaToleran() {
        val status = PushStatus.parse(
            Json.parseToJsonElement(
                """{"paired":true,"relay_url":"https://relay.thoragent.web.id",""" +
                    """"prefs":{"message":true,"cron":false},"device_name":"Pixel"}"""
            ).jsonObject
        )
        assertTrue(status.paired)
        assertEquals("https://relay.thoragent.web.id", status.relayUrl)
        assertEquals(PushPrefs(true, false), status.prefs)
        assertEquals("Pixel", status.deviceName)

        val kosong = PushStatus.parse(Json.parseToJsonElement("{}").jsonObject)
        assertFalse(kosong.paired)
        assertEquals(PushProtocol.DEFAULT_RELAY_URL, kosong.relayUrl)
    }

    @Test
    fun endpointPushKeGateway() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"paired":true,"relay_url":"https://relay.thoragent.web.id","prefs":{"message":true,"cron":true}}"""))
        server.enqueue(MockResponse().setBody("""{"paired":true,"relay_url":"https://relay.thoragent.web.id","prefs":{"message":true,"cron":false}}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        server.enqueue(MockResponse().setBody("""{"paired":false}"""))
        server.start()
        try {
            val gateway = RemoteGateway(
                Pairing(server.url("").toString().trimEnd('/'), "token-sesi")
            )
            val paired = gateway.pushPair(
                "token-fcm",
                PushProtocol.DEFAULT_RELAY_URL,
                "Pixel",
                PushPrefs()
            )
            assertTrue(paired.paired)
            val status = gateway.pushStatus()
            assertEquals(PushPrefs(true, false), status.prefs)
            gateway.pushPrefs(PushPrefs(message = true, cron = false))
            gateway.pushTest()
            gateway.pushUnpair()

            val pairReq = server.takeRequest()
            assertEquals("POST", pairReq.method)
            assertEquals("/api/mobile-push/pair", pairReq.path)
            assertEquals("token-sesi", pairReq.getHeader("X-Thor-Session-Token"))
            assertTrue(pairReq.body.readUtf8().contains("\"fcm_token\":\"token-fcm\""))

            val statusReq = server.takeRequest()
            assertEquals("GET", statusReq.method)
            assertEquals("/api/mobile-push/status", statusReq.path)

            val prefsReq = server.takeRequest()
            assertEquals("PUT", prefsReq.method)
            assertEquals("/api/mobile-push/prefs", prefsReq.path)
            assertTrue(prefsReq.body.readUtf8().contains("\"cron\":false"))

            val testReq = server.takeRequest()
            assertEquals("POST", testReq.method)
            assertEquals("/api/mobile-push/test", testReq.path)

            val unpairReq = server.takeRequest()
            assertEquals("DELETE", unpairReq.method)
            assertEquals("/api/mobile-push/pair", unpairReq.path)
        } finally {
            server.shutdown()
        }
    }
}
