package com.thoragent.app.core.push

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * PushModels — protokol push Thor sendiri (tahap 2, clean-room).
 *
 * HP pairing ke gateway Thor di komputer; gateway mendaftarkan install
 * ke relay Thor. Wake hanya membawa {kind, session_id} TANPA isi pesan,
 * jadi notifikasi di HP selalu generik dan isi diambil langsung dari
 * gateway saat aplikasi dibuka.
 */
object PushProtocol {
    const val DEFAULT_RELAY_URL = "https://relay.thoragent.web.id"
    const val KIND_MESSAGE = "message"
    const val KIND_TEST = "test"
    const val KIND_CRON = "cron"

    /** Relay kosong -> default Thor; tanpa skema dianggap https. */
    fun normalizeRelayUrl(raw: String?): String {
        var url = raw?.trim().orEmpty().trimEnd('/')
        if (url.isEmpty()) return DEFAULT_RELAY_URL
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }
        return url
    }
}

/** Preferensi notifikasi per jenis wake. */
data class PushPrefs(
    val message: Boolean = true,
    val cron: Boolean = true
) {
    fun toJson(): JsonObject = buildJsonObject {
        put(PushProtocol.KIND_MESSAGE, message)
        put(PushProtocol.KIND_CRON, cron)
    }

    companion object {
        fun fromJson(obj: JsonObject?): PushPrefs {
            if (obj == null) return PushPrefs()
            fun flag(key: String, fallback: Boolean): Boolean =
                (obj[key] as? JsonPrimitive)?.booleanOrNull ?: fallback
            return PushPrefs(
                message = flag(PushProtocol.KIND_MESSAGE, true),
                cron = flag(PushProtocol.KIND_CRON, true)
            )
        }
    }
}

/** Payload FCM data yang diterima HP: hanya kind + session_id. */
data class PushPayload(val kind: String, val sessionId: String) {
    /** Teks notifikasi generik — tidak pernah memuat isi pesan. */
    val notificationTitle: String get() = "Thor"
    val notificationText: String
        get() = when (kind) {
            PushProtocol.KIND_TEST -> "Notifikasi tes Thor sampai di HP ini."
            PushProtocol.KIND_CRON -> "Thor — tugas terjadwal selesai."
            else -> "Thor — ada pesan baru."
        }

    companion object {
        private val knownKinds = setOf(
            PushProtocol.KIND_MESSAGE,
            PushProtocol.KIND_TEST,
            PushProtocol.KIND_CRON
        )

        /** Kunci lain diabaikan; kind tak dikenal diperlakukan sebagai pesan. */
        fun parse(data: Map<String, String>): PushPayload {
            val rawKind = data["kind"]?.trim()?.lowercase().orEmpty()
            return PushPayload(
                kind = if (rawKind in knownKinds) rawKind else PushProtocol.KIND_MESSAGE,
                sessionId = data["session_id"]?.trim().orEmpty()
            )
        }
    }
}

/** Status pairing push sebagaimana dilaporkan gateway. */
data class PushStatus(
    val paired: Boolean,
    val relayUrl: String,
    val prefs: PushPrefs,
    val deviceName: String = ""
) {
    companion object {
        /** Toleran terhadap variasi nama field dari gateway. */
        fun parse(root: JsonObject): PushStatus {
            val paired = listOf("paired", "is_paired", "enabled")
                .firstNotNullOfOrNull { key ->
                    (root[key] as? JsonPrimitive)?.booleanOrNull
                } ?: false
            val relay = root["relay_url"]?.jsonPrimitive?.contentOrNull
            val prefsObj = (root["prefs"] as? JsonObject)
            return PushStatus(
                paired = paired,
                relayUrl = PushProtocol.normalizeRelayUrl(relay),
                prefs = PushPrefs.fromJson(prefsObj),
                deviceName = root["device_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }
    }
}

/** Badan permintaan pairing yang dikirim HP ke gateway. */
fun pushPairPayload(
    fcmToken: String,
    relayUrl: String,
    deviceName: String,
    prefs: PushPrefs
): JsonObject = buildJsonObject {
    put("fcm_token", fcmToken)
    put("relay_url", PushProtocol.normalizeRelayUrl(relayUrl))
    put("device_name", deviceName)
    put("prefs", prefs.toJson())
}

/** Badan permintaan ubah preferensi: {prefs:{...}}. */
fun pushPrefsPayload(prefs: PushPrefs): JsonObject = buildJsonObject {
    put("prefs", prefs.toJson())
}

/** Ambil objek prefs dari respons gateway bila ada. */
fun prefsFromResponse(root: JsonObject): PushPrefs =
    PushPrefs.fromJson(root["prefs"]?.let { runCatching { it.jsonObject }.getOrNull() })
