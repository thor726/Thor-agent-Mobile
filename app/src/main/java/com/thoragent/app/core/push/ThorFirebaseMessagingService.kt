package com.thoragent.app.core.push

import android.os.Build
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.thoragent.app.core.remote.Pairing
import com.thoragent.app.core.remote.RemoteGateway
import com.thoragent.app.data.keystore.KeystoreCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * ThorFirebaseMessagingService — menerima wake FCM dari relay Thor.
 *
 * Data message hanya {kind, session_id} (tanpa isi pesan): tampilkan
 * notifikasi generik, ketuk membuka tab Komputer, isi diambil langsung
 * dari gateway. Bila Firebase belum terkonfigurasi layanan ini tidak
 * pernah dipanggil dan aplikasi tetap jalan normal.
 */
class ThorFirebaseMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(message: RemoteMessage) {
        val payload = PushPayload.parse(message.data)
        ThorPush.showNotification(this, payload)
    }

    override fun onNewToken(token: String) {
        val pushPrefs = getSharedPreferences(PUSH_PREFS, MODE_PRIVATE)
        pushPrefs.edit().putString(KEY_FCM_TOKEN, token).apply()
        // Token berotasi: bila push sudah pairing, daftarkan ulang ke
        // gateway supaya relay selalu memegang token terbaru.
        if (!pushPrefs.getBoolean(KEY_PAIRED, false)) return
        val remotePrefs = getSharedPreferences(REMOTE_PREFS, MODE_PRIVATE)
        val address = remotePrefs.getString("address", "").orEmpty()
        if (address.isBlank()) return
        val sessionToken = KeystoreCrypto.decrypt(remotePrefs.getString("token", "") ?: "")
        val relayUrl = PushProtocol.normalizeRelayUrl(
            pushPrefs.getString(KEY_RELAY_URL, PushProtocol.DEFAULT_RELAY_URL)
        )
        val prefs = PushPrefs(
            message = pushPrefs.getBoolean(KEY_PREF_MESSAGE, true),
            cron = pushPrefs.getBoolean(KEY_PREF_CRON, true)
        )
        scope.launch {
            try {
                RemoteGateway(Pairing(address, sessionToken))
                    .pushPair(token, relayUrl, deviceName(), prefs)
            } catch (e: Exception) {
                // Gateway/relay belum terjangkau; pairing ulang bisa
                // dilakukan manual dari tab Komputer.
            }
        }
    }

    companion object {
        const val PUSH_PREFS = "thor_push"
        const val REMOTE_PREFS = "thor_remote"
        const val KEY_FCM_TOKEN = "fcm_token"
        const val KEY_PAIRED = "paired"
        const val KEY_RELAY_URL = "relay_url"
        const val KEY_PREF_MESSAGE = "pref_message"
        const val KEY_PREF_CRON = "pref_cron"

        fun deviceName(): String =
            listOf(Build.MANUFACTURER, Build.MODEL)
                .filter { !it.isNullOrBlank() }
                .joinToString(" ")
                .ifBlank { "Android" }
    }
}
